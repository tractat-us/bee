package us.tractat.bee.mcp

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import us.tractat.bee.a2ui.ComponentIds
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * A holder that redraws a prepared surface from a file each time the file changes, with a session
 * following that surface by its id (#323). `bee_surface_update` redraws it whole, in place: every
 * component, root included, and each data key. The id stays, so the follower's wait on it still
 * hears a click made after the redraw. A holder that opens a new id per redraw orphans the follower,
 * and a closed id can't be opened again, so in place is the only redraw that keeps a follower.
 *
 * A component the new spec leaves out stops being drawn, because the new root no longer reaches
 * it. The board keeps it in the surface's component map: bee never removes a key from a surface
 * document (tractat-us/kuilt#3126), so the test asserts on the tree under root, which is what the
 * renderer draws.
 */
class RedrawInPlaceTest {
    @Test
    fun aRedrawInPlaceKeepsTheIdAndTheFollowerWaitingOnIt() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val holder = rig.session("holder")
        val follower = rig.session("follower")
        val browser = rig.browser()
        val opened = holder.call(
            BeeTools.OPEN,
            mapOf("surfaceId" to "talk", "title" to "Intro", "components" to json(SLIDE_ONE), "data" to json("""{"heading":"Intro","step":1}""")),
        )
        browser.state.first { "talk" in it.openSurfaces() }
        // The follower starts where the prompt says to: from the cursor a listing of the surface returns.
        val cursor = follower.call(WaitTool.LIST, mapOf("surfaceId" to "talk")).json().getValue("cursor").jsonPrimitive.content
        val heard = async { follower.call(WaitTool.WAIT, mapOf("surfaceId" to "talk", "cursor" to cursor, "timeoutSeconds" to 60)) }

        val redrawn = holder.call(
            BeeTools.UPDATE,
            mapOf("surfaceId" to "talk", "title" to "Plan", "components" to json(SLIDE_TWO), "data" to json("""{"/heading":"Plan","/step":2}""")),
        )
        browser.state.first { it.meta("talk")?.title == "Plan" }
        browser.mutate { it.appendRecord(ReplicaId("web-iain"), click(it, "talk", "done")) }
        val waited = heard.await()

        val board = holder.call(BeeTools.BOARD, emptyMap()).json()
        val open = board.getValue("open").jsonArray.map { it.jsonObject }
        val talk = open.single()
        val record = waited.json()["record"]?.jsonObject
        assertAll(
            { assertEquals(null, opened.isError, "the first slide opens: ${opened.text()}") },
            { assertEquals(null, redrawn.isError, "the second slide redraws it: ${redrawn.text()}") },
            { assertEquals(listOf("talk"), open.map { it.getValue("surfaceId").jsonPrimitive.content }, "the id is unchanged, and no second surface opened") },
            { assertEquals("Plan", talk.getValue("title").jsonPrimitive.content, "the redraw retitled it") },
            { assertEquals(setOf("root", "heading", "points", "done", "done_label"), drawn(talk), "the tree under root is the new slide's, and next is gone from it") },
            { assertEquals(json("""{"heading":"Plan","step":2}"""), talk.getValue("data"), "the data is the new slide's") },
            { assertEquals(null, waited.isError, "the wait: ${waited.text()}") },
            { assertEquals("done", record?.getValue("componentId")?.jsonPrimitive?.content, "the follower hears the click made after the redraw: ${waited.text()}") },
        )
        rig.close()
    }

    /** The ids of [surface]'s components the renderer draws: root and every one it reaches. */
    private fun drawn(surface: JsonObject): Set<String> {
        val components = surface.getValue("components").jsonArray.associateBy { it.jsonObject.getValue("id").jsonPrimitive.content }
        tailrec fun reach(frontier: List<String>, seen: Set<String>): Set<String> {
            val next = frontier.filter { it !in seen && it in components }
            if (next.isEmpty()) return seen
            return reach(next.flatMap { ComponentIds.references(components.getValue(it).jsonObject) }, seen + next)
        }
        return reach(listOf("root"), emptySet())
    }

    private fun json(text: String) = Json.parseToJsonElement(text)

    private companion object {
        val SLIDE_ONE = """
            [{"id":"root","component":"Column","children":["heading","next"]},
             {"id":"heading","component":"Text","variant":"h2","text":{"@path":"/heading"}},
             {"id":"next","component":"Button","child":"next_label","action":{"event":{"name":"next","context":{}}}},
             {"id":"next_label","component":"Text","text":"Next"}]
        """.trimIndent()

        val SLIDE_TWO = """
            [{"id":"root","component":"Column","children":["heading","points","done"]},
             {"id":"heading","component":"Text","variant":"h2","text":{"@path":"/heading"}},
             {"id":"points","component":"Text","text":"- SSO first\n- passkeys later"},
             {"id":"done","component":"Button","child":"done_label","action":{"event":{"name":"done","context":{}}}},
             {"id":"done_label","component":"Text","text":"Done"}]
        """.trimIndent()
    }
}
