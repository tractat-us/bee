package us.tractat.bee.mcp

import kotlinx.coroutines.test.runTest
import us.tractat.kuilt.identity.DeviceKey
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How [HttpBridges] names a session over HTTP: for its person alone, whatever its tool; the page marks it 🤖. */
class SessionNameTest {
    @Test
    fun aSessionIsNamedForItsPersonAlone() = assertAll(
        { assertEquals("sam", HttpBridges.sessionNameFrom("sam", AgentTool.of("claude-code"))) },
        { assertEquals("sam", HttpBridges.sessionNameFrom("sam", AgentTool.of("codex-mcp-client"))) },
        { assertEquals("sam", HttpBridges.sessionNameFrom("sam", AgentTool.of(null)), "a client that gave no name") },
        { assertEquals("sam-claude", HttpBridges.sessionNameFrom("sam-claude", AgentTool.Claude), "a name is taken as given") },
        { assertEquals("sam", HttpBridges.sessionNameFrom(" s:a#m ", AgentTool.Claude), "':' and '#' dropped") },
    )

    @Test
    fun aSessionThatNamesNobodyGoesByItsTool() = assertAll(
        { assertEquals("claude", HttpBridges.sessionNameFrom(null, AgentTool.Claude)) },
        { assertEquals("codex", HttpBridges.sessionNameFrom(null, AgentTool.Codex)) },
        { assertEquals("agent", HttpBridges.sessionNameFrom(null, AgentTool.Other)) },
        { assertEquals("claude", HttpBridges.sessionNameFrom("  ", AgentTool.Claude), "a blank name is none") },
        { assertEquals("codex", HttpBridges.sessionNameFrom(":#", AgentTool.Codex), "nothing left once ':' and '#' go") },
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
        val keyed = Admitted.Keyed(DeviceKey.generate().id, persona = null)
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
