package us.tractat.bee.mcp

import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.tractat.bee.a2ui.NOTIONS_CATALOG_ID
import us.tractat.bee.a2ui.NotionActions
import us.tractat.bee.a2ui.SurfaceValidator
import us.tractat.bee.a2ui.SurfaceView
import us.tractat.bee.a2ui.toSurfaceView
import us.tractat.bee.core.ActionRecord
import us.tractat.bee.core.Basis
import us.tractat.bee.core.BoardClient
import us.tractat.bee.core.BoardState
import us.tractat.bee.core.ClaimOutcome
import us.tractat.bee.core.ClaimStatus
import us.tractat.bee.core.ClaimTable
import us.tractat.bee.core.ClaimTarget
import us.tractat.bee.core.ClaimToken
import us.tractat.bee.core.ClaimView
import us.tractat.bee.core.ClaimsConnection
import us.tractat.bee.core.ClaimsLink
import us.tractat.bee.core.DepartReason
import us.tractat.bee.core.PeerIdentity
import us.tractat.bee.core.PeerKind
import us.tractat.bee.core.Presence
import us.tractat.bee.core.PresenceEntry
import us.tractat.bee.core.SurfaceMeta
import us.tractat.bee.core.SurfaceRemoved
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * One Claude session on the board (spec §5.2): its replica, its claims, its identity and its
 * presence. Invariant: **no write leaves the bridge under a retired identity.** Before every write
 * it checks its own claim table; if the host has retired the identity, it takes a fresh one and
 * refuses the write, naming the retired identity, why, and the claims left orphaned.
 *
 * The bridge validates every surface it writes against the Notions catalog (A11) and refuses a
 * malformed one, naming the id or type, with the board unchanged.
 *
 * Its claims run over [claims], which rebuilds a dropped link. While no link is up, every claim
 * operation is refused with [CLAIMS_OFFLINE]. The retirement check reads both the claim table and
 * the board's mirror of every committed `Depart`, so it holds offline too, and while a fresh link
 * catches up from an empty table.
 *
 * The bridge outlives its links, so it keeps the record of which claims it handed to a caller
 * ([reserve], [handedOver]): a claim of its own that nobody received is given back ([giveBack])
 * and claimed again under a fresh token, never handed over under the old one.
 *
 * **Every claim it holds that nobody received is given back, whether or not a wait reaches it.**
 * It sweeps the live link's table as the link catches up (tractat-us/bee#31): a claim held as this
 * bridge, under a token no wait has in hand and no caller received, with no claim of its target in
 * flight here, is marked as being given back and released, queued until it commits. A claim in
 * flight is skipped, because between its verdict and its keep ([reserve], or [handedOver] for
 * `bee_claim`) its win is in nobody's hands yet; once it leaves flight the sweep looks again. A
 * wait's [giveBack] follows the same rule, so no win is given back from under the claim that won it.
 *
 * **A claim reassigned to this identity is handed to the session, never given back** (Task 11,
 * spec §6.4, bee#31). It's held as this bridge, and no wait or caller here received it, just like
 * a stranded late win, so the bridge's own record can't tell the two apart. The claim table can: a
 * hold a `Reassign` granted says so ([ClaimTable.reassigned]). The sweep leaves such a hold alone,
 * and a wait on its record's surface that finds it ([giveBack]) takes it into its hands
 * ([OwnClaim.Reassigned]) and returns the record under the grant's token, as for a win.
 *
 * @param author the [client]'s CRDT author (`mcp-<uuid>`), which every write names.
 * @param scope runs the sweep, for the bridge's lifetime.
 * @param syncWait how long a read waits for a fresh replica's first sync with the host ([awaitSynced]).
 */
@Suppress("TooManyFunctions")
class BeeBridge(
    private val client: BoardClient,
    private val author: ReplicaId,
    val claims: ClaimsConnection,
    private val identity: BridgeIdentity,
    private val presence: Presence,
    private val clock: () -> Instant,
    private val scope: CoroutineScope,
    private val syncWait: Duration = SYNC_WAIT,
) {
    private val retiring = Mutex()

    /**
     * A claim this bridge won, by target and token: in a wait's hands, handed to a caller, or
     * being given back. A claim being given back never returns to a wait's hands.
     */
    private enum class Reservation { InHand, HandedOver, GivingBack }

    /**
     * What this bridge's claims are to it, in one value so one update reads it all: the
     * [reservations] of the claims it won, and how many claims of each target are in flight
     * ([claiming]), from proposal until the win, if any, is reserved or handed over.
     */
    private data class Ledger(
        val reservations: Map<Pair<ClaimTarget, ClaimToken>, Reservation> = emptyMap(),
        val claiming: Map<ClaimTarget, Int> = emptyMap(),
    ) {
        fun with(key: Pair<ClaimTarget, ClaimToken>, reservation: Reservation) = copy(reservations = reservations + (key to reservation))

        fun entering(target: ClaimTarget) = copy(claiming = claiming + (target to (claiming[target] ?: 0) + 1))

        fun leaving(target: ClaimTarget): Ledger {
            val left = claiming.getValue(target) - 1
            return copy(claiming = if (left == 0) claiming - target else claiming + (target to left))
        }

        /** Nobody could still take [key]: it isn't reserved, and no claim of its target is in flight. */
        fun unclaimed(key: Pair<ClaimTarget, ClaimToken>) = key !in reservations && key.first !in claiming

        /**
         * What [key] is to this bridge's other claims. It's in reach while a wait has it in hand,
         * or while it's unreserved and a claim of its target is in flight, whose win isn't in
         * anyone's hands yet. A key already being given back is givable whatever is in flight.
         */
        fun standing(key: Pair<ClaimTarget, ClaimToken>): Standing = when (reservations[key]) {
            Reservation.HandedOver -> Standing.HandedOver
            Reservation.InHand -> Standing.InReach
            Reservation.GivingBack -> Standing.Givable
            null -> if (key.first in claiming) Standing.InReach else Standing.Givable
        }
    }

    private enum class Standing { HandedOver, InReach, Givable }

    private val ledger = MutableStateFlow(Ledger())

    @Volatile private var statusLine: String? = null

    /** The board as this bridge holds it. */
    val board: StateFlow<BoardState> get() = client.state

    /**
     * Waits up to [syncWait] for this bridge's replica to hold the board the host holds
     * ([BoardClient.synced]), so a read made the moment a session connects isn't of the empty
     * board its replica started with (bee#240). Answers at once once it has synced.
     *
     * @return whether it has synced; a read that goes on without says so
     */
    suspend fun awaitSynced(): Boolean = client.awaitSynced(syncWait)

    /**
     * The board, once this bridge's replica has synced with the host ([awaitSynced]). Every write
     * reads it first ([beforeWrite]): a write decided against the empty board a fresh replica
     * starts with would open a second copy of a surface that is there, refuse an update to one,
     * clear nothing, or miss this session's own departure (bee#240).
     *
     * @throws BoardNotSyncedRefusal if the board hasn't arrived within [syncWait]
     */
    private suspend fun syncedBoard(): BoardState {
        if (!awaitSynced()) throw BoardNotSyncedRefusal()
        return board.value
    }

    /** The identity the bridge acts as now. */
    val self: PeerIdentity get() = identity.current.value

    /**
     * Whether this bridge process opened surface [surfaceId] on [state], under its identity now or
     * any it held before a `/clear`. A surface whose meta hasn't reached this replica isn't.
     */
    fun opened(state: BoardState, surfaceId: String): Boolean = state.meta(surfaceId)?.openedBy in identity.held

    /** Whether a claims link is up. */
    val claimsOnline: Boolean get() = claims.link.value != null

    /** Everyone attached, as this bridge's replica sees them: one entry per identity. */
    suspend fun roster(): Map<PeerIdentity, PresenceEntry> = presence.roster.peers()

    /** Puts this session on the board's presence from the start, not only from its first tool call. */
    suspend fun announce() = presence.update(self, statusLine, clock())

    /** Counts a read-only call as acting, so a session that only reads is never quiet. */
    fun touch() = presence.touch(clock())

    /** Suspends until [target]'s status in the live link's table satisfies [done]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun awaitStatus(target: ClaimTarget, done: (ClaimStatus) -> Boolean) {
        claims.link.filterNotNull().flatMapLatest { it.client.table }.first { done(it.status(target)) }
    }

    /** This bridge's claim table, as the live link has folded it, or null while claims are offline. */
    fun claimTable(): ClaimTable? = claims.link.value?.client?.table?.value

    /**
     * The targets a `Reassign` granted this session that no wait or caller here has yet, as the
     * live link's table and this bridge's record change. Empty while claims are offline. A wait
     * takes such a record even past its cursor, since it passed it over while another held it.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val reassignedToSelf: Flow<Set<ClaimTarget>> =
        claims.link.flatMapLatest { it?.client?.table ?: flowOf(null) }.combine(ledger) { table, ledger ->
            table?.let { granted(it, ledger, self) }.orEmpty()
        }.distinctUntilChanged()

    private fun granted(table: ClaimTable, ledger: Ledger, who: PeerIdentity): Set<ClaimTarget> =
        table.targets.filter { (target, status) ->
            status is ClaimStatus.Held && status.holder == who && table.reassigned(target) && (target to status.token) !in ledger.reservations
        }.keys

    /**
     * Opens surface [surfaceId] with [components] and [data], then appends each of [appends], in
     * order, as a new entry of the append-only array at its pointer (A12).
     *
     * Each of [replaces] still open closes in the same write (bee#273), so no peer ever sees the
     * new surface beside one it supersedes. An id not on the board, or already closed, is passed
     * over, as is a repeat. Returns the ids it closed, in [replaces]' order. A surface can't
     * replace itself: that is a redraw, and `bee_surface_update` does it in place.
     */
    suspend fun open(
        surfaceId: String,
        title: String,
        components: List<JsonObject>,
        data: JsonObject,
        appends: List<Pair<String, JsonElement>>,
        replaces: List<String>,
    ): List<String> {
        if (surfaceId in replaces) {
            throw BridgeRefusal("Surface $surfaceId can't replace itself: bee_surface_update it to redraw it in place.")
        }
        val by = beforeWrite()
        val posted = mutableSetOf<JsonElement>()
        var closed = emptyList<String>()
        val collections = mutableListOf<Pair<String, JsonArray>>()
        // An object at the root stays one: take and ownAnswersOnly drop keys of it, never it.
        val held = ReadBackData.take("", data, SurfaceValidator.appendedBindings(components), collections) as JsonObject
        val rest = ReadBackData.ownAnswersOnly("", held, SurfaceValidator.answerBindings(components), by.toString()) as JsonObject
        write(surfaceId, posted) { state ->
            require(state.surfaceDoc(surfaceId) == null) { "Surface $surfaceId is already on the board; update or reopen it." }
            val now = clock()
            val opening: (BoardState) -> Patch<BoardState> = {
                it.openSurface(author, surfaceId, SurfaceMeta(title, NOTIONS_CATALOG_ID, by, now), components, rest)
            }
            // Decided against the very state the closes land on, as [clear] is.
            val open = state.openSurfaces().toSet()
            closed = replaces.distinct().filter { it in open }
            val closing = closed.map { id -> { s: BoardState -> s.closeSurface(author, id, now) } }
            joined(state, listOf(opening) + heldOrAppended(surfaceId, collections) + appendsTo(surfaceId, appends, posted) + closing)
        }
        return closed
    }

    /**
     * Retitles the surface to [title] unless it's null (bee#242), upserts [components] by id, writes
     * each of [data]'s pointers in order, then appends each of [appends] as a new entry of the
     * append-only array at its pointer (A12).
     */
    suspend fun update(
        surfaceId: String,
        title: String?,
        components: List<JsonObject>,
        data: List<Pair<String, JsonElement>>,
        appends: List<Pair<String, JsonElement>>,
    ) {
        val by = beforeWrite()
        val posted = mutableSetOf<JsonElement>()
        write(surfaceId, posted) { state ->
            // A removed id reads as no surface too, but it's gone for good: say so (bee#274).
            if (state.isRemoved(surfaceId)) throw SurfaceRemoved(surfaceId)
            // A doc whose open hasn't arrived (bee#171) is no surface yet, so it's refused, not written.
            requireNotNull(state.meta(surfaceId)) { "No surface $surfaceId on the board." }
            val view = requireNotNull(state.surfaceDoc(surfaceId)) { "No surface $surfaceId on the board." }.toSurfaceView(surfaceId)
            val collections = collections(view, components)
            val answers = SurfaceValidator.answerBindings(view.components.values + components)
            val writes = buildList<(BoardState) -> Patch<BoardState>> {
                title?.let { add { s -> s.retitleSurface(author, surfaceId, it) } }
                if (components.isNotEmpty()) add { it.updateComponents(author, surfaceId, components) }
                data.forEach { (path, value) ->
                    val taken = mutableListOf<Pair<String, JsonArray>>()
                    ReadBackData.take(path, value, collections, taken)
                        ?.let { ReadBackData.ownAnswersOnly(path, it, answers, by.toString()) }
                        ?.let { rest -> add { it.updateData(author, surfaceId, path, rest) } }
                    addAll(heldOrAppended(surfaceId, taken))
                }
                addAll(appendsTo(surfaceId, appends, posted))
            }
            joined(state, writes)
        }
    }

    /**
     * The append-only collections a data write to [view] reads as the entries they hold
     * ([ReadBackData]): each path the surface already holds appended, and each path a Poll or Chat
     * among its components, as [components] leave them, binds that holds nothing yet. A path written
     * as a whole array before the bridge could append stays one.
     */
    private fun collections(view: SurfaceView, components: List<JsonObject>): Set<String> {
        val after = view.components + components.mapNotNull { c -> (c["id"] as? JsonPrimitive)?.content?.let { it to c } }
        val unheld = SurfaceValidator.appendedBindings(after.values).filter { ReadBackData.valueAt(view.data, it) == null }
        return view.appended + unheld
    }

    /**
     * Writes for each of [collections], a pointer and the entries data names there: those the
     * collection holds already are passed over, and the rest are appended, in order. A Chat's
     * messages are never appended this way: a session posts only its own text, through append
     * ([append]), so one the Chat doesn't hold is refused. Nor is a Poll's option that names the id of
     * one the Poll holds: an option is never rewritten, so a relabel is refused, not appended twice.
     */
    private fun heldOrAppended(surfaceId: String, collections: List<Pair<String, JsonArray>>): List<(BoardState) -> Patch<BoardState>> =
        collections.map { (pointer, entries) ->
            { state: BoardState ->
                // Each write runs after the surface's open or the update's check that it's there.
                val view = requireNotNull(state.surfaceDoc(surfaceId)) { "No surface $surfaceId on the board." }.toSurfaceView(surfaceId)
                val held = ReadBackData.valueAt(view.data, pointer) as? JsonArray
                val missing = ReadBackData.missing(entries, held)
                val chat = NotionActions.chatAt(view, pointer)
                require(chat == null || missing.isEmpty()) {
                    "Chat \"$chat\" doesn't hold ${missing.size} of the messages data names at $pointer. Data there lists the " +
                        "messages the Chat holds, as bee_board reads them back; post a new one with append " +
                        "{\"$pointer\": [{\"text\": \"…\"}]}."
                }
                NotionActions.pollOptionsAt(view, pointer)?.let { poll ->
                    val heldIds = NotionActions.optionIds(held).toSet()
                    val relabelled = NotionActions.optionIds(JsonArray(missing)).filter { it in heldIds }
                    require(relabelled.isEmpty()) {
                        "Poll \"$poll\" already holds option ${relabelled.joinToString { "\"$it\"" }} at $pointer, and an option is " +
                            "never rewritten. Data there lists the options the Poll holds, as bee_board reads them back; add a new " +
                            "one, with a new id, through append."
                    }
                }
                joined(state, missing.map { entry -> { s: BoardState -> s.appendEntry(author, surfaceId, pointer, entry) } })
            }
        }

    private fun appendsTo(
        surfaceId: String,
        appends: List<Pair<String, JsonElement>>,
        posted: MutableSet<JsonElement>,
    ): List<(BoardState) -> Patch<BoardState>> = appends.map { (path, entry) -> { s: BoardState -> append(s, surfaceId, path, entry, posted) } }

    /**
     * Appends [entry] at [path] in surface [surfaceId] (A12). An append to a path a Chat binds is
     * this session's post (bee#214): the session sends only text, and the bridge stamps the message
     * with this identity, a fresh id and the time ([NotionActions.post]), adds it to [posted], then
     * records a `send` with `{id, text}`, as a page's Send does, so another session waiting on the
     * Chat hears it.
     */
    private fun append(state: BoardState, surfaceId: String, path: String, entry: JsonElement, posted: MutableSet<JsonElement>): Patch<BoardState> {
        val view = state.surfaceDoc(surfaceId)?.toSurfaceView(surfaceId)
        val chat = view?.let { NotionActions.chatAt(it, path) } ?: return state.appendEntry(author, surfaceId, path, entry)
        val by = self
        val at = clock()
        val message = NotionActions.post(chat, entry, by.toString(), "${author.value}.${posts.incrementAndGet()}", at)
        posted += message
        val appended = state.appendEntry(author, surfaceId, path, message).delta
        val record = ActionRecord(
            surfaceId = surfaceId,
            componentId = chat,
            actor = by,
            name = NotionActions.SEND,
            context = JsonObject(mapOf("id" to message.getValue("id"), "text" to message.getValue("text"))),
            basis = Basis.capture(state, surfaceId),
            at = at,
        )
        val recorded = state.piece(appended).appendRecord(author, record).delta
        return Patch(appended.piece(recorded))
    }

    /** How many Chat messages this bridge has posted: with [author], each one's id, unique to this process. */
    private val posts = AtomicLong()

    /** Whether this session wrote [record], under its identity now or one it held before a `/clear`. */
    fun wrote(record: ActionRecord): Boolean = record.actor in identity.held

    /** Each of [writes] reads the state the previous ones left (A13); the patch is their deltas joined. */
    private fun joined(state: BoardState, writes: List<(BoardState) -> Patch<BoardState>>): Patch<BoardState> {
        val (_, delta) = writes.fold(state to BoardState.EMPTY) { (s, d), w ->
            val step = w(s).delta
            s.piece(step) to d.piece(step)
        }
        return Patch(delta)
    }

    /**
     * Closes surface [surfaceId]; it keeps its content and records. A surface already closed is
     * left alone, so a repeated close keeps its first time and its place in the history strip. So is
     * one the host removed (bee#274): it was closed, and a removal is a close that lasts.
     */
    suspend fun close(surfaceId: String) {
        beforeWrite()
        client.mutateOrSkip { state ->
            val closed = state.isRemoved(surfaceId) || state.meta(surfaceId)?.closedAt != null
            if (closed) null else state.closeSurface(author, surfaceId, clock())
        }
    }

    /**
     * Closes every open surface but the host's, and deletes none. Returns the ids it closed. The
     * host's stay open: a join request closed under its device strands it until it expires (bee#71).
     */
    suspend fun clear(): List<String> {
        beforeWrite()
        var closed = emptyList<String>()
        // Decided against the very state the closes land on, as [close] is: a surface closed
        // meanwhile keeps its first closing.
        client.mutateOrSkip { state ->
            closed = state.openSurfaces().filter { requireNotNull(state.meta(it)) { "Open surface $it has no meta." }.openedBy.kind != PeerKind.Host }
            if (closed.isEmpty()) null else joined(state, closed.map { id -> { s: BoardState -> s.closeSurface(author, id, clock()) } })
        }
        return closed
    }

    /** Claims [target] for the caller to keep, as `bee_claim` does: a win is recorded as handed over. */
    suspend fun claim(target: ClaimTarget): ClaimOutcome = claim(target) { keptForCaller(target, it) }

    /** `bee_claim`'s keep: records a win of [target] as handed over to the caller, and answers [outcome]. */
    internal fun keptForCaller(target: ClaimTarget, outcome: ClaimOutcome): ClaimOutcome {
        if (outcome is ClaimOutcome.Won) handedOver(target, outcome.token)
        return outcome
    }

    /**
     * Claims [target] as this bridge, and settles the outcome with [keep] while the claim is still
     * in flight, so the sweep can't give a win back first. [keep] takes a win into a wait's hands
     * ([reserve]) or records it handed over ([handedOver]); a win it leaves is one nobody
     * received, and the sweep gives it back. A retired identity re-identifies and is refused.
     */
    internal suspend fun <T> claim(target: ClaimTarget, keep: suspend (ClaimOutcome) -> T): T {
        ledger.update { it.entering(target) }
        try {
            val outcome = live().client.claim(target, beforeWrite())
            // Retired as the claim committed: re-identify now, which refuses this call.
            if (outcome == ClaimOutcome.Retired) beforeWrite()
            return keep(outcome)
        } finally {
            ledger.update { it.leaving(target) }
        }
    }

    /**
     * Releases [target] under [token]: this session's own hold, or else the orphaning [token]
     * names, so a release decided on one orphaning is rejected once the target is orphaned again
     * (bee#83). A token this table doesn't show as this session's hold is read as an orphan's, so
     * a table that hasn't yet folded the orphaning still proposes the fenced release.
     *
     * A rebuilt link is published once it has folded a single entry, so the choice first waits,
     * up to [RELEASE_CATCH_UP], for the table to fold the entry [token] names; otherwise a hold
     * of this session's own would be read as an orphan's and its release rejected (bee#195).
     */
    suspend fun release(target: ClaimTarget, token: ClaimToken): Boolean {
        val client = live().client
        val by = beforeWrite()
        withTimeoutOrNull(RELEASE_CATCH_UP) { client.table.first { it.appliedIndex >= token.index } }
        return if (client.table.value.status(target) == ClaimStatus.Held(by, token)) {
            client.release(target, by, token)
        } else {
            client.releaseOrphan(target, by, orphan = token)
        }
    }

    /** Marks [target] done under [token]. */
    suspend fun done(target: ClaimTarget, token: ClaimToken): Boolean = live().client.complete(target, beforeWrite(), token)

    /** Releases [target] under [token] without the retirement check: the hand-back of a claim nobody received. */
    internal suspend fun releaseUnreceived(target: ClaimTarget, holder: PeerIdentity, token: ClaimToken) {
        ledger.update { it.with(target to token, Reservation.GivingBack) }
        claims.releaseUnreceived(ClaimsConnection.Unreceived(target, holder, token))
    }

    /**
     * Takes [token] on [target], just won by the wait's own claim, into that wait's hands. Call it
     * from the claim's keep, while the claim is still in flight. It can't find the token taken:
     * a token is won by exactly one claim, and while a claim of its target is in flight nothing
     * marks it, since the sweep skips it and [giveBack] answers [OwnClaim.InReach]. If it ever
     * does, it throws rather than let the wait pass a record it won.
     */
    internal fun reserve(target: ClaimTarget, token: ClaimToken) {
        val key = target to token
        ledger.update {
            check(key !in it.reservations) {
                "$token on $target was just won by a wait's claim, yet is already ${it.reservations[key]}: " +
                    "nothing may mark a token while a claim of its target is in flight."
            }
            it.with(key, Reservation.InHand)
        }
    }

    /**
     * Takes [token] on [target] out of a wait's hands, unreceived: a reassigned claim the wait
     * took ([OwnClaim.Reassigned]) but couldn't return. It stays this session's, for its next wait.
     */
    internal fun unreserve(target: ClaimTarget, token: ClaimToken) {
        ledger.update { if (it.reservations[target to token] == Reservation.InHand) it.copy(reservations = it.reservations - (target to token)) else it }
    }

    /** Records that [token] on [target] reached a caller. */
    internal fun handedOver(target: ClaimTarget, token: ClaimToken) {
        ledger.update { it.with(target to token, Reservation.HandedOver) }
    }

    /** Suspends until [token] on [target] is out of reach of this bridge's other claims: see [Ledger.standing]. */
    internal suspend fun awaitOutOfReach(target: ClaimTarget, token: ClaimToken) {
        ledger.first { it.standing(target to token) != Standing.InReach }
    }

    /**
     * Gives back this bridge's own claim of [target], held as [holder] under [token] in [table],
     * unless a caller received it or another claim of this bridge has it in reach: a wait has it
     * in hand, or a claim of [target] is in flight, whose win isn't in anyone's hands yet. That is
     * the rule the sweep follows. One update reads its standing and marks it as being given back;
     * then it's released. The caller claims the record again under a fresh token, and any release
     * of [token] still on its way to the voter is rejected.
     *
     * A hold a `Reassign` granted ([ClaimTable.reassigned]) is never given back: if nothing here
     * has it yet, the same update takes it into the caller's hands, and the caller returns it
     * ([OwnClaim.Reassigned]). [table] is the one the caller read [token] from, so the check
     * always runs against it.
     */
    internal suspend fun giveBack(table: ClaimTable, target: ClaimTarget, holder: PeerIdentity, token: ClaimToken): OwnClaim {
        val key = target to token
        if (table.reassigned(target) && table.status(target) == ClaimStatus.Held(holder, token)) {
            val taken = ledger.getAndUpdate { if (key in it.reservations) it else it.with(key, Reservation.InHand) }.reservations[key] == null
            if (taken) return OwnClaim.Reassigned(token)
        }
        val found = ledger.getAndUpdate { if (it.standing(key) == Standing.Givable) it.with(key, Reservation.GivingBack) else it }.standing(key)
        return when (found) {
            Standing.HandedOver -> OwnClaim.HandedOver
            Standing.InReach -> OwnClaim.InReach
            Standing.Givable ->
                if (claims.releaseUnreceived(ClaimsConnection.Unreceived(target, holder, token))) OwnClaim.GivenBack else OwnClaim.Queued
        }
    }

    init {
        scope.launch(CoroutineName("claims-sweep")) { sweep() }
    }

    /**
     * Gives back each claim held as this bridge that nobody could still take, as each table the
     * live link folds shows it, and again whenever the [ledger] changes. One update finds a key
     * unclaimed and marks it as being given back, so it's queued once, and a wait's [giveBack] of
     * it finds it givable. The release is queued on [claims], never tried here, so a failed try
     * can't leave a key marked and unqueued: the live link proposes it until it commits.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun sweep() {
        claims.link.filterNotNull().flatMapLatest { it.client.table }.combine(ledger) { table, _ -> table }.collect { table ->
            val who = self
            table.targets.forEach { (target, status) ->
                if (status !is ClaimStatus.Held || status.holder != who) return@forEach
                // Reassigned to this session: a wait on its record's surface returns it ([giveBack]).
                if (table.reassigned(target)) return@forEach
                if (markUnclaimed(target to status.token)) claims.queue(ClaimsConnection.Unreceived(target, who, status.token))
            }
        }
    }

    /** Marks [key] as being given back if nobody could still take it; true if it did. */
    private fun markUnclaimed(key: Pair<ClaimTarget, ClaimToken>): Boolean =
        ledger.getAndUpdate { if (it.unclaimed(key)) it.with(key, Reservation.GivingBack) else it }.unclaimed(key)

    private fun live(): ClaimsLink = claims.link.value ?: throw ClaimsOfflineRefusal()

    /** Suspends until a claims link is up. */
    suspend fun awaitClaims() {
        claims.link.filterNotNull().first()
    }

    /**
     * The session ended on purpose (spec §5.2): proposes `Depart(self, Left)` on the live claims
     * link, so the board shows it left, not crashed. Its claims are orphaned as for any departure.
     * Waits at most [within], so an exit never hangs on a host that's gone. True if it committed.
     *
     * With no live link it proposes nothing, since the process is ending and a queued `Depart`
     * would never be sent: the host departs the identity [DepartReason.Crashed] once its link is lost.
     */
    suspend fun leave(within: Duration): Boolean = withTimeoutOrNull(within) {
        retiring.withLock { claims.link.value?.depart(self, DepartReason.Left) }
    } == true

    /**
     * Departs this bridge's identity as [reason] and suspends until the `Depart` has committed: on
     * the live link now, or, with none up yet, queued on [claims] and proposed once one is. For a
     * bridge the host runs ([HttpBridges]), which outlives its session and has no exit to beat;
     * the caller bounds the wait.
     */
    suspend fun departCommitted(reason: DepartReason) {
        val who = retiring.withLock {
            val who = self
            if (claims.depart(who, reason)) return
            who
        }
        claims.pendingDeparts.first { pending -> pending.none { it.first == who } }
    }

    /** Sets the "working on…" line beside this session on the board. */
    suspend fun status(line: String?) {
        val by = beforeWrite()
        presence.update(by, line, clock())
        statusLine = line
    }

    /**
     * Runs [block] as one wait of this session, shown waiting on the board while it runs
     * ([Presence.waiting]); waiting is never quiet. A wait claims the records it meets, and each
     * claim's write posts presence too: those posts keep showing it waiting (bee#165).
     */
    suspend fun <T> waiting(block: suspend () -> T): T = presence.waiting(self, statusLine, clock(), block)

    /**
     * The identity to write as, after the retirement check. If the host retired the current
     * identity, a fresh one takes its place (the `/clear` path) and the write is refused. A write
     * on a replica that hasn't yet synced is refused too ([syncedBoard]).
     */
    private suspend fun beforeWrite(): PeerIdentity {
        // Outside the lock: a write waiting for the board holds up no other write's check.
        syncedBoard()
        return retiring.withLock { retirementCheck() }
    }

    private suspend fun retirementCheck(): PeerIdentity {
        val who = self
        val table = claims.link.value?.client?.table?.value
        // Synced: [beforeWrite] waited for it, and a replica never stops being synced.
        val mirrored = board.value
        val reason = table?.departReason(who) ?: mirrored.departures().firstOrNull { it.identity == who }?.reason
        if (reason == null) {
            presence.update(who, statusLine, clock())
            return who
        }
        val orphaned = orphanedBy(who, table, mirrored)
        identity.retire(reason)
        presence.update(self, statusLine, clock())
        throw BridgeRefusal(
            "This session was retired as $who ($reason), so the write was not made. " +
                "Claims it left orphaned: ${orphaned.ifEmpty { listOf("none") }.joinToString()}. " +
                "It now acts as $self; repeat the call to write as that identity.",
        )
    }

    /** The claims [who] left orphaned: from the table when it has caught up, else from the board's mirror. */
    private fun orphanedBy(who: PeerIdentity, table: ClaimTable?, mirrored: BoardState): List<String> {
        val fromTable = table?.targets.orEmpty().filterValues { it is ClaimStatus.Orphaned && it.holder == who }.keys.map { it.value }
        val fromBoard = mirrored.claims.entries.filterValues { it.status == ClaimView.ORPHANED && it.holder == who.toString() }.keys
        return (fromTable + fromBoard).distinct().sorted()
    }

    /**
     * Applies [f]'s patch only if surface [surfaceId] passes the Notions validator afterwards, and
     * leaves no binding unappended that wasn't already ([SurfaceValidator.appendErrors]), so a Poll
     * written before the bridge could append still takes updates. The check runs against the very
     * state the patch lands on.
     *
     * It also refuses a write after which a Chat on the surface shows a message no Chat on it
     * showed before, unless this write [posted] it, stamped as this session ([append]). So no
     * order of calls posts as anyone else: an entry appended raw to a path no Chat binds can't be
     * shown by binding a Chat there afterwards, new or rebound (#217).
     */
    private suspend fun write(surfaceId: String, posted: Set<JsonElement>, f: (BoardState) -> Patch<BoardState>) {
        var errors = emptyList<String>()
        var refused: IllegalArgumentException? = null
        client.mutateOrSkip { state ->
            val patch = try {
                f(state)
            } catch (bad: IllegalArgumentException) {
                refused = bad
                return@mutateOrSkip null
            }
            val prior = state.surfaceDoc(surfaceId)?.toSurfaceView(surfaceId)
            val before = prior?.let(SurfaceValidator::appendErrors).orEmpty()
            val after = state.piece(patch.delta).surfaceDoc(surfaceId)?.toSurfaceView(surfaceId)
            errors = after?.let {
                SurfaceValidator.errors(it) + (SurfaceValidator.appendErrors(it) - before.toSet()) + unposted(it, prior, posted)
            }.orEmpty()
            patch.takeIf { errors.isEmpty() }
        }
        refused?.let { throw BridgeRefusal(it.message ?: "The write was refused.") }
        if (errors.isNotEmpty()) throw BridgeRefusal("Surface $surfaceId was not written: ${errors.joinToString(" ")}")
    }

    /** The refusal, if [after] has a Chat showing entries neither [prior] showed nor this write [posted]. */
    private fun unposted(after: SurfaceView, prior: SurfaceView?, posted: Set<JsonElement>): List<String> {
        val shown = SurfaceValidator.chatEntries(after) - prior?.let(SurfaceValidator::chatEntries).orEmpty() - posted
        return if (shown.isEmpty()) {
            emptyList()
        } else {
            listOf(
                "A Chat would show ${shown.size} message(s) this session didn't post through it. Post with append on the " +
                    "Chat's messages, {\"text\": \"…\"}, and bind a new or moved Chat only to a path no message is in yet.",
            )
        }
    }
}

/** What [BeeBridge.giveBack] found for a claim of the bridge's own. */
internal sealed interface OwnClaim {
    /** A caller received it: the record is passed over. */
    data object HandedOver : OwnClaim

    /** Another claim of this bridge has won it or may still win it: wait that out. */
    data object InReach : OwnClaim

    /** Released, or no longer held under its token: claim the record again. */
    data object GivenBack : OwnClaim

    /** Its release didn't commit now and is queued until it does: back off, then claim again. */
    data object Queued : OwnClaim

    /** A `Reassign` granted it to this session, under [token], now in the caller's hands: return the record. */
    data class Reassigned(val token: ClaimToken) : OwnClaim
}

/** How long [BeeBridge.release] waits for its link's table to fold the entry of the token it is given. */
private val RELEASE_CATCH_UP: Duration = 5.seconds

/**
 * How long a read waits for a fresh replica's first sync ([BeeBridge.awaitSynced]). The host's
 * own bridges sync over loopback in tens of milliseconds, and a laptop's within a round trip or
 * two plus the board's size on the wire; past this the read answers with what it has.
 */
val SYNC_WAIT: Duration = 3.seconds

/** A write the bridge refused, with a message for the agent that names why. */
open class BridgeRefusal(message: String) : Exception(message)

/** A claim operation refused because no claims link is up: [CLAIMS_OFFLINE]. */
class ClaimsOfflineRefusal : BridgeRefusal(CLAIMS_OFFLINE)

/** A write refused because this bridge's replica hasn't synced with the host yet: [BOARD_NOT_SYNCED]. */
class BoardNotSyncedRefusal : BridgeRefusal(BOARD_NOT_SYNCED)

/** What a write answers while the board hasn't arrived from the host. */
const val BOARD_NOT_SYNCED: String =
    "The board hasn't arrived from the host yet, so nothing was written: a write made now could miss what is on it. Try again shortly."

/** What a claim operation answers while no claims link is up. */
const val CLAIMS_OFFLINE: String =
    "Claims offline: the bridge can't reach the host's claims voter and is reconnecting. Nothing was claimed; try again shortly."
