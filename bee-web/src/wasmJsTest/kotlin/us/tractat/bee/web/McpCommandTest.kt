package us.tractat.bee.web

import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

/**
 * The lines Join's "A Claude" offers: a teammate's, with this tab's key, for every folder; the
 * owner's, the kit's bridge first and a URL for one folder only; each with a line for Codex; every
 * URL shell-safe.
 */
class McpCommandTest {
    private val origin = "http://192.168.1.20:8233"

    private companion object {
        const val PIN = "wXj99HtPuQVrT_jSM2wxwfSmlb1p2AuVDpjgJOBM20s"
    }

    @Test
    fun aKeyedViewerGetsTheKeyAndTheirName() {
        assertEquals(
            "claude mcp remove --scope user bee >/dev/null 2>&1; claude mcp add --scope user --transport http bee 'http://192.168.1.20:8233/mcp?k=s3cr3t&name=alex'",
            McpCommand.of(origin, Access.Keyed("s3cr3t"), Viewer.Named("alex")).line,
        )
    }

    /** A hosted board's page is `https://`, behind its proxy (bee#145): the line is too, so it needs no trust step. */
    @Test
    fun aKeyedViewerOnAHostedBoardGetsAnHttpsLine() {
        assertEquals(
            "claude mcp remove --scope user bee >/dev/null 2>&1; claude mcp add --scope user --transport http bee 'https://bee.tractat.us/mcp?k=s3cr3t&name=iain'",
            McpCommand.of("https://bee.tractat.us", Access.Keyed("s3cr3t"), Viewer.Named("iain")).line,
        )
    }

    /** On the host's own machine a user-scope bee would bring every `claude` there onto the board. */
    @Test
    fun aLoopbackViewerIsOfferedTheKitsBridgeFirstAndAUrlForOneFolder() {
        val command = assertIs<McpCommand.Owner>(McpCommand.of("http://127.0.0.1:8233", Access.Loopback, Viewer.Named("iain")))
        assertAll(
            { assertEquals("claude --mcp-config ~/.bee/mcp.json --allowedTools 'mcp__bee__*'", command.line) },
            { assertEquals("claude mcp add --transport http bee 'http://127.0.0.1:8233/mcp?name=iain'", command.folderLine) },
            { assertFalse("--scope user" in command.line + command.folderLine, "the owner is never offered --scope user") },
        )
    }

    /** `codex mcp add` replaces a `bee` it already has, so the teammate's Codex line needs no removal first. */
    @Test
    fun aKeyedViewerGetsACodexLineWithTheSameUrl() {
        assertEquals(
            "codex mcp add bee --url 'http://192.168.1.20:8233/mcp?k=s3cr3t&name=alex'",
            McpCommand.of(origin, Access.Keyed("s3cr3t"), Viewer.Named("alex")).codexLine,
        )
    }

    /** The owner's Codex line is for one run only, as the kit's line is: `codex mcp add` would reach every Codex here. */
    @Test
    fun theOwnersCodexLineSetsBeeForOneSessionOnly() {
        val line = McpCommand.of("http://127.0.0.1:8233", Access.Loopback, Viewer.Named("sam")).codexLine
        assertAll(
            {
                assertEquals(
                    "codex -c 'mcp_servers.bee.url=\"http://127.0.0.1:8233/mcp?name=sam\"'",
                    line,
                )
            },
            { assertFalse("mcp add" in line, "the owner is never offered a user-wide Codex entry") },
        )
    }

    /** The owner's URL sits in a TOML string inside a shell word: a `"` or `\` can't end the string, nor a `'` the word. */
    @Test
    fun anOriginCanNotBreakTheOwnersCodexLine() {
        assertEquals(
            "codex -c 'mcp_servers.bee.url=\"http://a'\\''\\\"\\\\.example:8233/mcp?name=alex\"'",
            McpCommand.Owner("http://a'\"\\.example:8233", Viewer.Named("alex")).codexLine,
        )
    }

    @Test
    fun anUnnamedViewerGetsThePlaceholder() {
        assertAll(
            {
                assertEquals(
                    "claude mcp remove --scope user bee >/dev/null 2>&1; claude mcp add --scope user --transport http bee 'http://192.168.1.20:8233/mcp?k=s3cr3t&name=you'",
                    McpCommand.of(origin, Access.Keyed("s3cr3t"), Viewer.Unnamed).line,
                )
            },
            {
                assertEquals(
                    "claude mcp add --transport http bee 'http://127.0.0.1:8233/mcp?name=you'",
                    McpCommand.Owner("http://127.0.0.1:8233", Viewer.Unnamed).folderLine,
                )
            },
        )
    }

    /** A quote in a name would end the shell's single quote; `&` or a space would break the query. */
    @Test
    fun aNameCanNotBreakTheQuoteOrTheQuery() {
        val name = Viewer.Named("o'brien & co")
        assertAll(
            {
                assertEquals(
                    "claude mcp remove --scope user bee >/dev/null 2>&1; claude mcp add --scope user --transport http bee 'http://192.168.1.20:8233/mcp?k=a%2Bb&name=o'\\''brien%20%26%20co'",
                    McpCommand.of(origin, Access.Keyed("a+b"), name).line,
                )
            },
            {
                assertEquals(
                    "claude mcp add --transport http bee 'http://127.0.0.1:8233/mcp?name=o'\\''brien%20%26%20co'",
                    McpCommand.Owner("http://127.0.0.1:8233", name).folderLine,
                )
            },
        )
    }

    /** On a `--lan` host's TLS page a teammate's Claude joins by bee's bridge, which pins the host's CA: no HTTP line. */
    @Test
    fun offLoopbackTheLineIsTheBridge() {
        val command = McpCommand.Bridge("https://192.168.1.20:8233", "s3cr3t", PIN, Viewer.Named("alex"))
        val host = "'https://192.168.1.20:8233/?k=s3cr3t&ca=$PIN'"
        assertAll(
            {
                assertEquals(
                    "claude mcp remove --scope user bee >/dev/null 2>&1; claude mcp add --scope user bee --env BEE_HOST=$host --env BEE_SESSION_NAME='alex' -- bee-mcp",
                    command.line,
                )
            },
            { assertEquals("codex mcp add bee --env BEE_HOST=$host --env BEE_SESSION_NAME='alex' -- bee-mcp", command.codexLine) },
            { assertFalse("--transport http" in command.line + command.codexLine) },
        )
    }

    @Test
    fun onlyAKeyedTlsLanPageJoinsByTheBridge() {
        assertAll(
            { assertEquals(true, McpCommand.joinsByBridge("https://192.168.1.20:8233"), "a LAN address") },
            { assertEquals(true, McpCommand.joinsByBridge("https://alice.local:8233"), "a .local name") },
            { assertEquals(true, McpCommand.joinsByBridge("https://[fd12::1]:8233"), "unique-local IPv6") },
            { assertEquals(false, McpCommand.joinsByBridge("https://bee.tractat.us"), "a hosted board") },
            { assertEquals(false, McpCommand.joinsByBridge("http://192.168.1.20:8233"), "an --unencrypted page") },
            { assertEquals(false, McpCommand.joinsByBridge("http://127.0.0.1:8233"), "loopback") },
        )
    }

    @Test
    fun aNameWithAQuoteStaysOneWord() {
        val line = McpCommand.Bridge("https://192.168.1.20:8233", "a+b", PIN, Viewer.Named("o'brien; \$(x)")).line
        assertAll(
            { assertEquals(true, "BEE_SESSION_NAME='o'\\''brien; \$(x)' -- bee-mcp" in line, line) },
            { assertEquals(true, "?k=a%2Bb&ca=$PIN'" in line, line) },
        )
    }

    /**
     * A browser keeps `'`, `;` and `$(` in a host name (`new URL("http://a'b.example/").origin`), so
     * the origin is quoted with the rest: each `'` closes the quote, adds an escaped `'`, and reopens
     * it, and the `;` and `$(` stay inside quotes, one inert word.
     */
    @Test
    fun anOriginCanNotBreakTheQuote() {
        val hostile = "http://a';\$(touch x).example:8233"
        assertAll(
            {
                assertEquals(
                    "claude mcp remove --scope user bee >/dev/null 2>&1; claude mcp add --scope user --transport http bee 'http://a'\\'';$(touch x).example:8233/mcp?k=s3cr3t&name=alex'",
                    McpCommand.of(hostile, Access.Keyed("s3cr3t"), Viewer.Named("alex")).line,
                )
            },
            {
                assertEquals(
                    "claude mcp add --transport http bee 'http://a'\\'';$(touch x).example:8233/mcp?name=alex'",
                    assertIs<McpCommand.Owner>(McpCommand.of(hostile, Access.Loopback, Viewer.Named("alex"))).folderLine,
                )
            },
        )
    }
}
