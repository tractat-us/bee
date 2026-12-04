package us.tractat.bee.mcp

import kotlinx.coroutines.test.runTest
import us.tractat.kuilt.identity.DeviceKey
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How [HttpBridges] names a session over HTTP: who it is for, then the tool its client is (bee#224). */
class SessionNameTest {
    @Test
    fun aSessionIsNamedForItsPersonThenItsTool() = assertAll(
        { assertEquals("sam-claude", HttpBridges.sessionNameFrom("sam", AgentTool.of("claude-code")), "Claude Code's name is unchanged") },
        { assertEquals("sam-codex", HttpBridges.sessionNameFrom("sam", AgentTool.of("codex-mcp-client"))) },
        { assertEquals("sam-agent", HttpBridges.sessionNameFrom("sam", AgentTool.of("some-editor"))) },
        { assertEquals("sam-agent", HttpBridges.sessionNameFrom("sam", AgentTool.of(null)), "a client that gave no name") },
        { assertEquals("codex", HttpBridges.sessionNameFrom(null, AgentTool.Codex), "no name: the tool alone") },
        { assertEquals("claude", HttpBridges.sessionNameFrom("  ", AgentTool.Claude), "a blank name is none") },
        { assertEquals("sam-claude", HttpBridges.sessionNameFrom(" s:a#m ", AgentTool.Claude), "':' and '#' dropped") },
    )

    /** `?name=claude` shows as `claude`, not `claude-claude`. */
    @Test
    fun aNameThatAlreadyEndsInTheToolGetsItOnce() = assertAll(
        { assertEquals("claude", HttpBridges.sessionNameFrom("claude", AgentTool.Claude)) },
        { assertEquals("sam-claude", HttpBridges.sessionNameFrom("sam-claude", AgentTool.Claude)) },
        { assertEquals("Sam-Claude", HttpBridges.sessionNameFrom("Sam-Claude", AgentTool.Claude), "matched whatever the case") },
        { assertEquals("codex", HttpBridges.sessionNameFrom("codex", AgentTool.Codex)) },
        { assertEquals("claude-codex", HttpBridges.sessionNameFrom("claude", AgentTool.Codex), "another tool's suffix still gets this one's") },
    )

    @Test
    fun aClientsToolIsReadLooselyFromItsName() = assertAll(
        { assertEquals(AgentTool.Claude, AgentTool.of("Claude-Code")) },
        { assertEquals(AgentTool.Codex, AgentTool.of("Codex")) },
        { assertEquals(AgentTool.Other, AgentTool.of("")) },
    )

    /** No name, or the page's placeholder, is nobody's, whichever tool presents it. */
    @Test
    fun onlyAChosenNameOnATokenOrOnLoopbackResumes() = runTest {
        val keyed = Admitted.Keyed(DeviceKey.generate().id)
        assertAll(
            { assertTrue(HttpBridges.resumable("sam", Admitted.Token())) },
            { assertTrue(HttpBridges.resumable("sam", Admitted.Local())) },
            { assertFalse(HttpBridges.resumable("sam", Admitted.JoinLink()), "the join link's key is everyone's") },
            { assertFalse(HttpBridges.resumable("sam", keyed), "a keyed call shows no key its session could be kept under") },
            { assertFalse(HttpBridges.resumable(null, Admitted.Token()), "no name") },
            { assertFalse(HttpBridges.resumable(" ", Admitted.Token()), "a blank name") },
            { assertFalse(HttpBridges.resumable(HttpBridges.PLACEHOLDER_NAME, Admitted.Token()), "the page's placeholder") },
        )
    }

    @Test
    fun theClientsNameIsReadFromInitialize() = assertAll(
        {
            val body = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"codex-mcp-client","version":"0"}}}"""
            assertEquals("codex-mcp-client", HttpBridges.clientNameIn(body))
        },
        { assertNull(HttpBridges.clientNameIn("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}"""), "no clientInfo") },
        { assertNull(HttpBridges.clientNameIn("""{"params":{"clientInfo":{"name":7}}}"""), "a name that isn't a string") },
        { assertNull(HttpBridges.clientNameIn("""[{"params":{}}]"""), "not one message") },
        { assertNull(HttpBridges.clientNameIn("not json"), "not JSON") },
    )
}
