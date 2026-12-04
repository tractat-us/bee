package us.tractat.bee.mcp

import io.modelcontextprotocol.kotlin.sdk.shared.RequestOptions
import kotlinx.coroutines.test.runTest
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Every tool the bridge serves refuses an argument its input schema doesn't declare, naming it and
 * the arguments it does take (bee#351). A session once passed `bee_list_actions` a `cursor` it
 * didn't take, the key was dropped, and every poll listed every record from the start. The tools
 * come from `tools/list`, so a tool added later is covered without an edit here.
 */
class StrictArgumentsTest {
    private val options = RequestOptions(timeout = 5.minutes)

    @Test
    fun everyToolRefusesAnArgumentItsSchemaDoesNotDeclare() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val ada = rig.session("ada")
        val tools = ada.mcp.listTools(options = options).tools

        val refusals = tools.associate { tool ->
            tool.name to ada.call(tool.name, mapOf(UNDECLARED to "x"))
        }
        val declared = tools.associate { it.name to it.inputSchema.properties?.keys.orEmpty() }

        assertAll(
            {
                val served = tools.map { it.name }
                assertTrue(served.containsAll(listOf(WaitTool.LIST, WaitTool.WAIT, BeeTools.BOARD, BeeTools.OPEN)), "the bridge serves its tools: $served")
            },
            *refusals.map { (name, result) ->
                {
                    assertTrue(result.isError == true && UNDECLARED in result.text(), "$name refuses $UNDECLARED by name: ${result.text()}")
                }
            }.toTypedArray(),
            *refusals.map { (name, result) ->
                {
                    val missing = declared.getValue(name).filterNot { it in result.text() }
                    assertTrue(missing.isEmpty(), "$name's refusal lists what it takes, missing $missing: ${result.text()}")
                }
            }.toTypedArray(),
        )
        rig.close()
    }

    private companion object {
        /** No tool declares it. */
        const val UNDECLARED = "notAnArgument"
    }
}
