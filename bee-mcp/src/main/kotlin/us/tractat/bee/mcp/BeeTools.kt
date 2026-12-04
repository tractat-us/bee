package us.tractat.bee.mcp

import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import us.tractat.bee.a2ui.NotionActions
import us.tractat.bee.a2ui.toSurfaceView
import us.tractat.bee.core.BoardState
import us.tractat.bee.core.ClaimOutcome
import us.tractat.bee.core.ClaimTarget
import us.tractat.bee.core.PeerIdentity
import us.tractat.bee.core.PeerKind
import us.tractat.bee.core.PresenceEntry

/**
 * The bridge's board, record and claim tools (spec §5.2; the wait tools are [WaitTool]).
 *
 * Every tool that puts what the session asks for on the board says so first: its description
 * starts "Puts … on the shared board, visible to everyone attached", so sharing is always an
 * explicit act (§9). `bee_wait_action` writes too, a claim on a record a person made and the
 * session's waiting mark, but it shares nothing from the session's context, so it isn't one.
 */
object BeeTools {
    const val BOARD = "bee_board"
    const val OPEN = "bee_surface_open"
    const val UPDATE = "bee_surface_update"
    const val CLOSE = "bee_surface_close"
    const val CLEAR = "bee_board_clear"
    const val DONE = "bee_action_done"
    const val CLAIM = "bee_claim"
    const val RELEASE = "bee_release"
    const val PRESENCE = "bee_presence"

    /** The tools that put what the session asks for on the board, each described as sharing. */
    val WRITING: Set<String> = setOf(OPEN, UPDATE, CLOSE, CLEAR, DONE, CLAIM, RELEASE, PRESENCE)

    /** The phrase every writing tool's description ends its first clause with. */
    const val SHARED = "on the shared board, visible to everyone attached"

    fun register(server: Server, bridge: BeeBridge) {
        server.addTool(
            name = BOARD,
            toolAnnotations = ToolHints.READ,
            description = "Reads the shared board: the open surfaces with their components and data, the closed " +
                "surface ids (newest first), who is attached, each claim the host has mirrored, and whether this " +
                "session's claims are online. You is this session's own identity. Attached lists each peer once: " +
                "agents, and the people and room screens with the board open, leaving out any that departed. peopleAttached " +
                "counts the people and room screens attached now. A person's lastActedAt is when their page loaded, " +
                "not whether they are still here: one listed in attached is on the board now. A claim a person " +
                "reassigned to this session shows here as held by it; the record itself arrives through " +
                "bee_wait_action, on its surface or board-wide, with its token. Just after connecting it waits a " +
                "moment for the board to arrive; synced false means it hadn't, and the board shown may be missing surfaces.",
            inputSchema = ToolSchema(properties = JsonObject(emptyMap())),
        ) { _ ->
            bridge.touch()
            val synced = bridge.awaitSynced()
            answer(board(bridge.board.value, bridge.self, bridge.roster().values, bridge.claimsOnline, synced))
        }
        server.addTool(
            name = OPEN,
            toolAnnotations = ToolHints.write(destructive = false, idempotent = true),
            description = "Puts a new surface $SHARED. Takes surfaceId, title, components (A2UI v1.0 components " +
                "from the Notions catalog, one with id \"root\"), an optional data object, and an optional append, " +
                "which maps a JSON Pointer to the entries appended there, each its own entry a vote can name. A " +
                "malformed surface is refused, naming the bad id or type, and the board is unchanged. To redraw a " +
                "surface, even wholesale, bee_surface_update it in place; never open a new id per revision, which " +
                "loses every session waiting on the old one. A new surface " +
                "that supersedes old ones names them in replaces: each still open closes as it opens, and the " +
                "result's closed lists them. A closed surface is removed a day after its close, and its id is " +
                "refused for good after that: use a new surfaceId. Notions adds " +
                "Poll, which binds question, options and answers by {\"@path\": \"/…\"}: question revisions and " +
                "options: append to add; a read-back's data reopens as-is (options as strings or {id, label}). " +
                "answers is an object keyed by peer, which each answer writes; a session never writes another " +
                "peer's answer, so a read-back's answers are passed over. It also adds " +
                "Board, which binds columns and cards, each {items: {<id>: …}, order: [<id>]}, a column {title, " +
                "owner?} and a card {label, column, href?, detail?, busy?}: href, an http: or https: URL, makes the label " +
                "a link, and detail is one short line under it; an empty href or detail clears it. busy true shows a working " +
                "marker while you work on the card; set it false when done. A drop moves a card to another column, or to a place in one: its record's before is the card it now sits above, null when last, and a drop whose from equals its column is a reorder. " +
                "Chat binds messages, appended {id, author, text, at}: post one with append {\"/messages\": " +
                "[{\"text\": \"…\"}]}, text only (plain, at most ${NotionActions.MAX_MESSAGE_LENGTH} characters), and " +
                "the bridge stamps your identity, id and time. Each answer, drop or message is also an action record. " +
                "A Sketch frame is at most min(80vh, 720px) tall and scrolls inside past that: put long prose in a Text surface.",
            inputSchema = schema(required = listOf("surfaceId", "title", "components")) {
                putJsonObject("surfaceId") { put("type", "string") }
                putJsonObject("title") { put("type", "string") }
                putJsonObject("components") { put("type", "array"); putJsonObject("items") { put("type", "object") } }
                putJsonObject("data") { put("type", "object") }
                appendProperty()
                putJsonObject(REPLACES) {
                    put("type", "array")
                    putJsonObject("items") { put("type", "string") }
                    put("description", "Ids of the surfaces this one supersedes, closed as it opens; one not open is passed over.")
                }
            },
        ) { request ->
            tool {
                val id = request.string("surfaceId")
                val replaces = request.stringsOrEmpty(REPLACES)
                val closed = bridge.open(id, request.string("title"), request.objects("components"), request.objectOrEmpty("data"), request.appends(), replaces)
                answer(buildJsonObject { put("opened", id); put("closed", JsonArray(closed.map(::JsonPrimitive))) })
            }
        }
        server.addTool(
            name = UPDATE,
            toolAnnotations = ToolHints.write(destructive = true, idempotent = false),
            description = "Puts changes to a surface $SHARED. A title retitles it in place: the surface keeps its id " +
                "and its place on the board. Components are upserted by id. Data is written at JSON Pointers (data " +
                "maps each pointer to its value). Entries are appended (append maps each pointer to an array of new " +
                "entries), and an appended entry, like a Poll's option, is never rewritten. Refused, with the board " +
                "unchanged, if the result would be malformed. To redraw the surface whole, send every component of " +
                "the new spec, root included, and each top-level data key: a component the new root no longer " +
                "reaches stops showing. The id stays, so a session waiting on it keeps hearing it. A data path keeps " +
                "its type, and an object written there merges its keys. Never close and reopen a surface to redraw it. " +
                "To keep drags, read the surface with bee_board and save that as your spec before you redraw: its data " +
                "goes back as it reads, and a Poll's options or a Chat's messages it already holds are passed over, " +
                "as is another peer's Poll answer. Read back right before you redraw; a redraw from an older " +
                "read-back undoes moves made since.",
            inputSchema = schema(required = listOf("surfaceId")) {
                putJsonObject("surfaceId") { put("type", "string") }
                putJsonObject("title") { put("type", "string"); put("description", "The surface's new title. Omitted, the title is left alone.") }
                putJsonObject("components") { put("type", "array"); putJsonObject("items") { put("type", "object") } }
                putJsonObject("data") { put("type", "object"); put("description", "Pointer to value, e.g. {\"/count\": 2}.") }
                appendProperty()
            },
        ) { request ->
            tool {
                val id = request.string("surfaceId")
                val data = request.objectOrEmpty("data").entries.map { it.key to it.value }
                bridge.update(id, request.optional("title"), request.objectsOrEmpty("components"), data, request.appends())
                answer(buildJsonObject { put("updated", id) })
            }
        }
        server.addTool(
            name = CLOSE,
            toolAnnotations = ToolHints.write(destructive = true, idempotent = true),
            description = "Puts a surface's closing $SHARED. A closed surface keeps its content and records for a day, then the host " +
                "removes it. To redraw a surface, bee_surface_update it in place instead: its id can't be opened again.",
            inputSchema = schema(required = listOf("surfaceId")) { putJsonObject("surfaceId") { put("type", "string") } },
        ) { request ->
            tool {
                val id = request.string("surfaceId")
                bridge.close(id)
                answer(buildJsonObject { put("closed", id) })
            }
        }
        server.addTool(
            name = CLEAR,
            toolAnnotations = ToolHints.write(destructive = true, idempotent = true),
            description = "Puts a cleared board $SHARED: closes every open surface but the host's, and deletes none.",
            inputSchema = ToolSchema(properties = JsonObject(emptyMap())),
        ) { _ -> tool { answer(buildJsonObject { put("closed", JsonArray(bridge.clear().map(::JsonPrimitive))) }) } }
        server.addTool(
            name = DONE,
            toolAnnotations = ToolHints.write(destructive = false, idempotent = true),
            description = "Puts a handled record $SHARED: completes the claim bee_wait_action returned, under " +
                "its token. Refused if the token is stale.",
            inputSchema = schema(required = listOf("recordId", "token")) {
                putJsonObject("recordId") { put("type", "string") }
                putJsonObject("token") { put("type", "string") }
                putJsonObject("result") { put("type", "string") }
            },
        ) { request ->
            tool {
                val record = BoardActionSource.parseRecordId(request.string("recordId"))
                val done = bridge.done(BoardActionSource.target(record), BoardActionSource.parseToken(request.string("token")))
                if (!done) throw BridgeRefusal("Record ${request.string("recordId")} was not completed: the token is stale or the claim isn't yours.")
                answer(buildJsonObject { put("done", request.string("recordId")) })
            }
        }
        server.addTool(
            name = CLAIM,
            toolAnnotations = ToolHints.write(destructive = false, idempotent = false),
            description = "Puts a claim $SHARED: takes a target (record:<author>:<seq> or card:<surfaceId>/<cardId>) " +
                "for this session, through the host. Returns won with a token, lost with the holder, or unavailable.",
            inputSchema = schema(required = listOf("target")) { putJsonObject("target") { put("type", "string") } },
        ) { request -> tool { answer(outcome(bridge.claim(ClaimTarget(request.string("target"))))) } }
        server.addTool(
            name = RELEASE,
            toolAnnotations = ToolHints.write(destructive = false, idempotent = true),
            description = "Puts a release $SHARED: frees a target this session holds, under its token, or an " +
                "orphaned target, under the token bee_board's claimViews show for it. Frees nothing once the " +
                "target is orphaned again under another token: read the board and decide again.",
            inputSchema = schema(required = listOf("target", "token")) {
                putJsonObject("target") { put("type", "string") }
                putJsonObject("token") { put("type", "string") }
            },
        ) { request ->
            tool {
                val token = BoardActionSource.parseToken(request.string("token"))
                answer(buildJsonObject { put("released", bridge.release(ClaimTarget(request.string("target")), token)) })
            }
        }
        server.addTool(
            name = PRESENCE,
            toolAnnotations = ToolHints.write(destructive = false, idempotent = true),
            description = "Puts this session's \"working on…\" line $SHARED, beside its name. Omit status to clear it.",
            inputSchema = schema(required = emptyList()) { putJsonObject("status") { put("type", "string") } },
        ) { request ->
            tool {
                bridge.status(request.optional("status"))
                answer(buildJsonObject { put("as", bridge.self.toString()) })
            }
        }
    }

    @Suppress("LongParameterList")
    private fun board(
        state: BoardState,
        you: PeerIdentity,
        roster: Collection<PresenceEntry>,
        claimsOnline: Boolean,
        synced: Boolean,
    ): JsonObject = buildJsonObject {
        put("you", you.toString())
        // A departed identity never comes back, though its last presence entry lingers until it ages out.
        val gone = state.departures().map { it.identity }.toSet()
        val attached = roster.filterNot { it.identity in gone }.sortedBy { it.identity.toString() }
        // Stated outright: a follower read an old lastActedAt as gone and stopped mid-talk.
        put("peopleAttached", attached.count { it.identity.kind == PeerKind.Human })
        put(
            "open",
            buildJsonArray {
                state.openSurfaces().forEach { id ->
                    val meta = state.meta(id)!!
                    val view = state.surfaceDoc(id)!!.toSurfaceView(id)
                    add(
                        buildJsonObject {
                            put("surfaceId", id)
                            put("title", meta.title)
                            put("openedBy", meta.openedBy.toString())
                            put("components", JsonArray(view.components.values.toList()))
                            put("data", view.data)
                        },
                    )
                }
            },
        )
        put("closed", JsonArray(state.closedSurfaces().map(::JsonPrimitive)))
        put(
            "claimViews",
            JsonObject(state.claims.entries.mapValues { (_, v) -> buildJsonObject { put("status", v.status); put("holder", v.holder); put("token", v.token) } }),
        )
        put("departed", JsonArray(state.departures().map { JsonPrimitive("${it.identity} (${it.reason})") }))
        put(
            "attached",
            JsonArray(
                attached.map { entry ->
                    buildJsonObject {
                        put("identity", entry.identity.toString())
                        put("status", entry.status)
                        put("waiting", entry.waiting)
                        put("lastActedAt", entry.lastActedAt.toString())
                    }
                },
            ),
        )
        put("claims", if (claimsOnline) "online" else "offline")
        // Only when it isn't: a replica that synced once holds the board from then on (bee#240).
        if (!synced) put("synced", false)
    }

    private fun outcome(outcome: ClaimOutcome): JsonObject = buildJsonObject {
        when (outcome) {
            is ClaimOutcome.Won -> { put("outcome", "won"); put("token", BoardActionSource.tokenText(outcome.token)) }
            is ClaimOutcome.Lost -> { put("outcome", "lost"); put("holder", outcome.holder.toString()) }
            ClaimOutcome.Unavailable -> put("outcome", "unavailable")
            ClaimOutcome.Retired -> put("outcome", "retired")
        }
    }

    private fun schema(required: List<String>, properties: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        ToolSchema(properties = buildJsonObject(properties), required = required)

    private fun answer(json: JsonObject) = CallToolResult(content = listOf(TextContent(json.toString())), structuredContent = json)

    /** Runs a tool, turning a refusal or a malformed argument into a tool error that names it. */
    private inline fun tool(block: () -> CallToolResult): CallToolResult = try {
        block()
    } catch (refused: BridgeRefusal) {
        CallToolResult(content = listOf(TextContent(refused.message.orEmpty())), isError = true)
    } catch (bad: IllegalArgumentException) {
        CallToolResult(content = listOf(TextContent(bad.message.orEmpty())), isError = true)
    }

    private fun CallToolRequest.arg(key: String): JsonElement? = arguments?.get(key)?.takeUnless { it is JsonNull }

    private fun CallToolRequest.optional(key: String): String? = when (val v = arg(key)) {
        null -> null
        is JsonPrimitive -> v.content.takeIf { v.isString } ?: throw IllegalArgumentException("$key must be a string; got $v.")
        else -> throw IllegalArgumentException("$key must be a string; got $v.")
    }

    private fun CallToolRequest.string(key: String): String = optional(key) ?: throw IllegalArgumentException("$key is required.")

    private fun CallToolRequest.objects(key: String): List<JsonObject> =
        (arg(key) as? JsonArray ?: throw IllegalArgumentException("$key must be an array of objects."))
            .map { it as? JsonObject ?: throw IllegalArgumentException("$key must be an array of objects; got $it.") }

    private fun CallToolRequest.objectsOrEmpty(key: String): List<JsonObject> = if (arg(key) == null) emptyList() else objects(key)

    private fun CallToolRequest.stringsOrEmpty(key: String): List<String> = when (val v = arg(key)) {
        null -> emptyList()
        is JsonArray -> v.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw IllegalArgumentException("$key must be an array of strings; got $it.") }
        else -> throw IllegalArgumentException("$key must be an array of strings; got $v.")
    }

    /** `bee_surface_open`'s list of the surfaces the new one supersedes (bee#273). */
    private const val REPLACES = "replaces"

    /** The `append` argument both surface writes take: a pointer to the entries appended there. */
    private fun kotlinx.serialization.json.JsonObjectBuilder.appendProperty() = putJsonObject(APPEND) {
        put("type", "object")
        put("description", "Pointer to entries appended, e.g. {\"/options\": [\"Tacos\"]}.")
    }

    /** [APPEND]'s entries, one pair per entry, in order: `{"/options": ["a", "b"]}` is two. */
    private fun CallToolRequest.appends(): List<Pair<String, JsonElement>> =
        objectOrEmpty(APPEND).entries.flatMap { (pointer, entries) ->
            val array = entries as? JsonArray
                ?: throw IllegalArgumentException("$APPEND maps each pointer to an array of entries; $pointer has $entries.")
            array.map { pointer to it }
        }

    private const val APPEND = "append"

    private fun CallToolRequest.objectOrEmpty(key: String): JsonObject = when (val v = arg(key)) {
        null -> JsonObject(emptyMap())
        is JsonObject -> v
        else -> throw IllegalArgumentException("$key must be an object; got $v.")
    }
}
