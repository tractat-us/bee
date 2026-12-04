package us.tractat.bee.mcp

import io.modelcontextprotocol.kotlin.sdk.server.ClientConnection
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ProgressNotification
import io.modelcontextprotocol.kotlin.sdk.types.ProgressNotificationParams
import io.modelcontextprotocol.kotlin.sdk.types.ProgressToken
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * `bee_wait_action` and `bee_list_actions`: waiting on a surface, or on all of the session's own
 * surfaces, without polling, bounded (A10). `surfaceId` names the one surface, and `surfaceIds`
 * several ([ActionScope.Surfaces]), as a session following a board it didn't open names them;
 * without either, or blank, both read the surfaces this session opened ([ActionScope.Board]).
 *
 * A wait returns within its timeout, 45 s unless the caller picks another up to 60 s, so it ends
 * before a client's tool-call timeout does. While it holds, it sends a progress notification every
 * `progressEvery` to a caller that asked for progress.
 */
object WaitTool {
    const val WAIT = "bee_wait_action"
    const val LIST = "bee_list_actions"
    val DEFAULT_TIMEOUT: Duration = 45.seconds
    val MAX_TIMEOUT: Duration = 60.seconds

    fun register(server: Server, source: ActionSource, progressEvery: Duration = 10.seconds) {
        require(progressEvery.isPositive()) { "progressEvery must be positive: $progressEvery" }
        server.addTool(
            name = WAIT,
            toolAnnotations = ToolHints.write(destructive = false, idempotent = false),
            description = "Waits for the next action record on the shared board, such as a click or a card dragged. " +
                "Omit surfaceId to wait on all of your own surfaces at once, the ones this session opened, including ones " +
                "opened after the wait began: the way to react to whatever a person does on any of them. Another session's " +
                "surfaces are left out, so two sessions never take each other's clicks. Pass surfaceId to wait on that one surface only, " +
                "or surfaceIds to wait on several at once, as when following a board someone else opened: name only the surfaces you were asked to follow. " +
                "Returns {record?, timedOut, cursor} within timeoutSeconds (default 45, at most 60); the record names its surfaceId. " +
                "Pass the returned cursor to the next call to keep reading from where this one stopped, in any scope. " +
                "A record is returned with the claim token this session holds it under; one whose claim a person " +
                "reassigned to this session, from another that left, arrives here too, under the reassign's token. " +
                "A record this session wrote itself, such as its own Chat message, never arrives: you never hear yourself. " +
                "A pairing surface the host opened, such as a join request, is refused: the host handles its records.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("surfaceId") {
                        put("type", "string")
                        put("description", "The one surface to wait on; omit to wait on all of your own surfaces.")
                    }
                    putJsonObject("surfaceIds") {
                        put("type", "array")
                        putJsonObject("items") { put("type", "string") }
                        put("description", "Several surfaces to wait on at once, in place of surfaceId; omit to wait on all of your own surfaces.")
                    }
                    putJsonObject(CURSOR) {
                        put("type", "string")
                        put("description", "The cursor a previous call returned; omit to start from the beginning.")
                    }
                    putJsonObject("timeoutSeconds") {
                        put("type", "integer")
                        put("minimum", 1)
                        put("maximum", MAX_TIMEOUT.inWholeSeconds)
                        put("default", DEFAULT_TIMEOUT.inWholeSeconds)
                    }
                },
            ),
        ) { request -> waitAction(request, source, progressEvery) }
        server.addTool(
            name = LIST,
            toolAnnotations = ToolHints.READ,
            description = "Lists the action records on the shared board, without waiting. " +
                "Omit surfaceId to list the records on all of your own surfaces, the ones this session opened; pass it to list that one surface's, " +
                "or surfaceIds to list several surfaces' at once. " +
                "Returns {records, cursor}; each record names its surfaceId. Pass the cursor a previous call returned, as cursor " +
                "(the name bee_wait_action uses) or as since, to list only the records after it. Records this session wrote itself are left out, and a pairing surface " +
                "the host opened is refused, as bee_wait_action does both. Just after connecting it waits a moment for the " +
                "board to arrive; synced false means it hadn't, and records may be missing.",
            inputSchema = ToolSchema(
                properties = buildJsonObject {
                    putJsonObject("surfaceId") {
                        put("type", "string")
                        put("description", "The one surface to list; omit to list all of your own surfaces.")
                    }
                    putJsonObject("surfaceIds") {
                        put("type", "array")
                        putJsonObject("items") { put("type", "string") }
                        put("description", "Several surfaces to list at once, in place of surfaceId.")
                    }
                    putJsonObject(CURSOR) {
                        put("type", "string")
                        put("description", "The cursor a previous call returned; omit to list from the beginning.")
                    }
                    putJsonObject(SINCE) {
                        put("type", "string")
                        put("description", "The same as cursor, by its older name; pass one or the other.")
                    }
                },
            ),
        ) { request -> listActions(request, source) }
    }

    private suspend fun ClientConnection.waitAction(
        request: CallToolRequest,
        source: ActionSource,
        progressEvery: Duration,
    ): CallToolResult = refusing {
        val scope = request.scope()
        val cursor = request.optionalString(CURSOR)
        val timeout = request.timeout()
        val progressToken = request.params.meta?.progressToken
        val result = coroutineScope {
            val ticker = progressToken?.let { launch { sendProgress(it, scope, timeout, progressEvery) } }
            try {
                source.next(scope, cursor, timeout)
            } finally {
                ticker?.cancel()
            }
        }
        CallToolResult(content = listOf(TextContent(result.toJson().toString())), structuredContent = result.toJson())
    }

    private suspend fun ClientConnection.sendProgress(
        token: ProgressToken,
        scope: ActionScope,
        timeout: Duration,
        every: Duration,
    ) {
        var held = Duration.ZERO
        while (true) {
            delay(every)
            held += every
            notification(
                ProgressNotification(
                    ProgressNotificationParams(
                        progressToken = token,
                        progress = held.inWholeSeconds.toDouble(),
                        total = timeout.inWholeSeconds.toDouble(),
                        message = when (scope) {
                            is ActionScope.Surface -> "Waiting on ${scope.id}"
                            is ActionScope.Surfaces -> "Waiting on ${scope.ids.joinToString(", ")}"
                            ActionScope.Board -> "Waiting on your surfaces"
                        },
                    ),
                ),
            )
        }
    }

    private suspend fun listActions(request: CallToolRequest, source: ActionSource): CallToolResult = refusing {
        val page = source.list(request.scope(), request.listCursor())
        val json = buildJsonObject {
            put("records", JsonArray(page.records))
            put("cursor", page.cursor)
            // Only when it isn't, as bee_board says it (bee#240).
            if (!page.synced) put("synced", false)
        }
        CallToolResult(content = listOf(TextContent(json.toString())), structuredContent = json)
    }

    private fun WaitResult.toJson(): JsonObject = buildJsonObject {
        record?.let { put("record", it) }
        put("timedOut", timedOut)
        put("cursor", cursor)
    }

    /** A malformed argument, refused back to the caller as a tool error that names it. */
    private class Refusal(message: String) : Exception(message)

    private inline fun refusing(block: () -> CallToolResult): CallToolResult = try {
        block()
    } catch (e: Refusal) {
        CallToolResult(content = listOf(TextContent(e.message.orEmpty())), isError = true)
    } catch (e: BridgeRefusal) {
        // The source's own refusal, such as a retirement met mid-wait: the agent needs its words.
        CallToolResult(content = listOf(TextContent(e.message.orEmpty())), isError = true)
    }

    /** A string argument, or `null` when it's absent or JSON `null`. Any other type is refused. */
    private fun CallToolRequest.optionalString(key: String): String? {
        val value = arguments?.get(key)
        return when {
            value == null || value is JsonNull -> null
            value is JsonPrimitive && value.isString -> value.content
            else -> throw Refusal("$key must be a string; got $value.")
        }
    }

    /**
     * `bee_list_actions`' cursor, passed as `cursor`, the name `bee_wait_action` uses, or as `since`,
     * its older name (bee#351). Both at once is refused rather than one silently winning.
     */
    private fun CallToolRequest.listCursor(): String? {
        val cursor = optionalString(CURSOR)
        val since = optionalString(SINCE)
        if (cursor != null && since != null) throw Refusal("Pass $CURSOR or $SINCE, not both: they are the same argument.")
        return cursor ?: since
    }

    private const val CURSOR = "cursor"
    private const val SINCE = "since"

    /**
     * `surfaceId` and `surfaceIds`, together: the surfaces they name, one or several, or the
     * session's own surfaces when both are absent or blank. A `surfaceIds` that isn't an array of
     * strings is refused.
     */
    private fun CallToolRequest.scope(): ActionScope {
        val named = (listOfNotNull(optionalString("surfaceId")) + optionalStrings("surfaceIds")).filterNot(String::isBlank).toSet()
        return when (named.size) {
            0 -> ActionScope.Board
            1 -> ActionScope.Surface(named.single())
            else -> ActionScope.Surfaces(named)
        }
    }

    /** An array-of-strings argument, empty when it's absent or JSON `null`. Anything else is refused. */
    private fun CallToolRequest.optionalStrings(key: String): List<String> {
        val value = arguments?.get(key)
        if (value == null || value is JsonNull) return emptyList()
        val refusal = Refusal("$key must be an array of strings; got $value.")
        val array = value as? JsonArray ?: throw refusal
        return array.map { element -> (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw refusal }
    }

    /**
     * `timeoutSeconds`: a JSON integer from 1 to 60, [DEFAULT_TIMEOUT] when absent. A string such as
     * `"30"` is refused rather than read as a number, because the schema says integer.
     */
    private fun CallToolRequest.timeout(): Duration {
        val value = arguments?.get("timeoutSeconds")
        if (value == null || value is JsonNull) return DEFAULT_TIMEOUT
        val bound = "timeoutSeconds must be a whole number from 1 to ${MAX_TIMEOUT.inWholeSeconds}"
        val seconds = (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?: throw Refusal("$bound; got $value.")
        if (seconds !in 1..MAX_TIMEOUT.inWholeSeconds) throw Refusal("$bound; got $seconds.")
        return seconds.seconds
    }
}
