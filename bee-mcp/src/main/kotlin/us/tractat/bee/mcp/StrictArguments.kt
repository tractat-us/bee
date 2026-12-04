package us.tractat.bee.mcp

import io.modelcontextprotocol.kotlin.sdk.server.RegisteredTool
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.Tool

/**
 * Every tool refuses an argument its input schema doesn't declare, naming it and the arguments the
 * tool takes (bee#351). A session passed `bee_list_actions` a `cursor` it didn't then take; the key
 * was dropped, so every poll listed every record from the start, and a loop acting on each record
 * took a machine down. The check reads each tool's own schema, so a new argument can't drift from it.
 */
internal object StrictArguments {
    /**
     * Rewraps every tool [server] serves so that it checks its arguments first. Call it once, after
     * every tool is registered and before any session connects: the SDK has no hook ahead of a tool's
     * handler, so each tool is removed and added back wrapped.
     */
    fun enforce(server: Server) {
        val registered = server.tools.values.toList()
        server.removeTools(registered.map { it.tool.name })
        server.addTools(registered.map(::strict))
    }

    private fun strict(registered: RegisteredTool): RegisteredTool {
        val handler = registered.handler
        return registered.copy(
            handler = { request ->
                refusal(registered.tool, request.arguments?.keys.orEmpty()) ?: handler(request)
            },
        )
    }

    /** The refusal for [given] arguments [tool] doesn't declare, or `null` when it declares them all. */
    private fun refusal(tool: Tool, given: Set<String>): CallToolResult? {
        val accepted = tool.inputSchema.properties?.keys.orEmpty()
        val unknown = given - accepted
        if (unknown.isEmpty()) return null
        val named = unknown.sorted().joinToString(", ")
        val takes = if (accepted.isEmpty()) "it takes no arguments" else "it takes ${accepted.joinToString(", ")}"
        val noun = if (unknown.size == 1) "an argument" else "arguments"
        return CallToolResult(
            content = listOf(TextContent("${tool.name} doesn't take $noun named $named; $takes.")),
            isError = true,
        )
    }
}
