package us.tractat.bee.mcp

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration

/**
 * Where `bee_wait_action` and `bee_list_actions` read action records from: one surface's, or the
 * whole board's ([ActionScope]).
 *
 * Task 7 supplies the board-backed source, which claims each record before returning it. Task 5
 * only fixes the shape, so the tools and their bounds can be proved against a fake.
 *
 * Cursors are opaque, and only a source makes them. A caller passes back the cursor it was last
 * handed, or `null` when it has seen nothing yet, and never builds one itself.
 */
interface ActionSource {
    /**
     * Holds until a record in [scope] arrives after [cursor], or [timeout] passes.
     *
     * Returns within [timeout]: the bound belongs to the source, because only the source knows the
     * cursor to hand back when nothing came.
     */
    suspend fun next(scope: ActionScope, cursor: String?, timeout: Duration): WaitResult

    /**
     * The records in [scope] after [since] (all of them when `null`), without waiting for any. A
     * source whose board hasn't arrived yet may wait for it, briefly ([ActionPage.synced]).
     */
    suspend fun list(scope: ActionScope, since: String?): ActionPage
}

/** [ActionSource.next] on the one surface [surfaceId]. */
suspend fun ActionSource.next(surfaceId: String, cursor: String?, timeout: Duration): WaitResult =
    next(ActionScope.Surface(surfaceId), cursor, timeout)

/** [ActionSource.list] on the one surface [surfaceId]. */
suspend fun ActionSource.list(surfaceId: String, since: String?): ActionPage = list(ActionScope.Surface(surfaceId), since)

/** Which records a wait or a list reads. */
sealed interface ActionScope {
    /** The records on surface [id] alone. */
    data class Surface(val id: String) : ActionScope

    /**
     * The records on the surfaces named in [ids], in sequence order across them: one wait loop
     * following several surfaces, as a session following a presenter's board does. Each is taken
     * in as a [Surface] scope takes it in, whoever opened it; a surface not named stays out.
     */
    data class Surfaces(val ids: Set<String>) : ActionScope {
        init {
            require(ids.isNotEmpty()) { "A Surfaces scope names at least one surface." }
        }
    }

    /**
     * The records on this session's own surfaces: those its bridge process opened, under its
     * identity now or one it held before a `/clear`, including surfaces opened after the wait
     * began. Never another session's surfaces, the companion's, an orphan decision or a pairing
     * surface, whose records other handlers take (spec §5.2).
     */
    data object Board : ActionScope
}

/**
 * What one wait ended with: a [record] and the [cursor] after it, or [timedOut] with no record.
 *
 * After a timeout, [cursor] is still a position to resume from. It may have moved past records the
 * caller could no longer claim (another session took them), so it need not equal the cursor passed in.
 */
data class WaitResult(val record: JsonObject?, val timedOut: Boolean, val cursor: String) {
    init {
        require((record == null) == timedOut) { "A wait either returns a record or times out: $this" }
    }
}

/**
 * The records one `list` read, and the cursor to read on from. [synced] is false when the board
 * they were read from hadn't yet arrived from the host, so records may be missing (bee#240).
 */
data class ActionPage(val records: List<JsonObject>, val cursor: String, val synced: Boolean = true)

/**
 * The source the bridge runs with until Task 7 joins it to the board: no scope ever has a record,
 * so every wait times out at its bound and every list is empty.
 */
object NoActions : ActionSource {
    override suspend fun next(scope: ActionScope, cursor: String?, timeout: Duration): WaitResult {
        delay(timeout)
        return WaitResult(record = null, timedOut = true, cursor = cursor ?: START)
    }

    override suspend fun list(scope: ActionScope, since: String?): ActionPage = ActionPage(emptyList(), since ?: START)

    /** The cursor of a caller that has seen nothing yet. */
    const val START = "0"
}
