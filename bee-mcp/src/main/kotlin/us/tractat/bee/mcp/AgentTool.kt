package us.tractat.bee.mcp

/**
 * The agent tool an MCP client over HTTP is, by the name it gives in `initialize`'s `clientInfo`.
 * A session that names nobody goes by its tool's [fallbackName] ([HttpBridges.sessionNameFrom]);
 * one that names a person goes by the person's name alone, and the page marks it 🤖 as an agent.
 */
enum class AgentTool(val fallbackName: String) {
    /** Claude Code, whose `clientInfo` is `claude-code`. */
    Claude("claude"),

    /** Codex, whose `clientInfo` is `codex-mcp-client`. */
    Codex("codex"),

    /** Any other client, or one that gave no name: a neutral name that claims no tool. */
    Other("agent"),
    ;

    companion object {
        /** The tool a client that calls itself [clientName] is: matched loosely, as names carry versions and dashes. */
        fun of(clientName: String?): AgentTool {
            val name = clientName.orEmpty().lowercase()
            return when {
                "claude" in name -> Claude
                "codex" in name -> Codex
                else -> Other
            }
        }
    }
}
