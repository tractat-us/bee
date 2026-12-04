package us.tractat.bee.mcp

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * A session that keeps a surface's spec in a file redraws it from what `bee_board` read back: the
 * components `bee_board` returns go back to `bee_surface_open` and `bee_surface_update` unchanged,
 * and draw the same surface. Bindings read back as A2UI v1.0's `{"@path"}`. The bridge validates
 * Poll, Board and Chat bindings in that spelling; other properties pass through and are upgraded on
 * read. Either way no conversion pass is needed.
 */
class SurfaceRoundTripTest {
    @Test
    fun componentsReadBackFromTheBoardReopenAndUpdateUnchanged() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val ada = rig.session("ada")
        val first = ada.call(
            BeeTools.OPEN,
            mapOf(
                "surfaceId" to "talk",
                "title" to "Talk",
                "components" to Json.parseToJsonElement(COMPONENTS).jsonArray,
                "data" to Json.parseToJsonElement("""{"now":"Intro","idea":"","rows":[],"answers":{}}"""),
                "append" to Json.parseToJsonElement("""{"/question":["Which first?"],"/options":["SSO","Passkeys"]}"""),
            ),
        )
        // Read leniently, so a refused open fails on its own message below rather than here.
        val readBack = ada.components()["talk"] ?: JsonArray(emptyList())

        val reopened = ada.call(
            BeeTools.OPEN,
            mapOf("surfaceId" to "talk_again", "title" to "Talk", "components" to readBack),
        )
        val updated = ada.call(BeeTools.UPDATE, mapOf("surfaceId" to "talk", "components" to readBack))
        val after = ada.components()
        assertAll(
            { assertEquals(null, first.isError, "the spec opens: ${first.text()}") },
            { assertEquals(null, reopened.isError, "the read-back components reopen as they are: ${reopened.text()}") },
            { assertEquals(null, updated.isError, "the read-back components update as they are: ${updated.text()}") },
            { assertEquals(readBack, after["talk_again"], "the reopened surface is the same surface") },
            { assertEquals(readBack, after["talk"], "updating with what was read back changes nothing") },
            { assertEquals(Json.parseToJsonElement(COMPONENTS).jsonArray.byId(), readBack.byId(), "the board reads the spec back as written") },
        )
        rig.close()
    }

    /**
     * A Board card's busy passes the bridge and reads back as written: set while an agent works on
     * the card, cleared with false when it's done (bee never removes a key, so false is the clear).
     * Control: a busy that isn't true or false is refused, so the green writes above mean something.
     */
    @Test
    fun aBoardCardsBusyIsWrittenAndClearedAndReadsBack() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val ada = rig.session("ada")
        val opened = ada.call(
            BeeTools.OPEN,
            mapOf(
                "surfaceId" to "questions",
                "title" to "Questions",
                "components" to Json.parseToJsonElement(BOARD).jsonArray,
                "data" to Json.parseToJsonElement(
                    """{"columns":{"items":{"asked":{"title":"Asked"}},"order":["asked"]},""" +
                        """"cards":{"items":{"q1":{"label":"Why?","column":"asked","busy":true}},"order":["q1"]}}""",
                ),
            ),
        )
        val whileBusy = ada.busy("questions", "q1")
        val cleared = ada.call(BeeTools.UPDATE, mapOf("surfaceId" to "questions", "data" to Json.parseToJsonElement("""{"/cards/items/q1/busy": false}""")))
        val afterClear = ada.busy("questions", "q1")
        val refused = ada.call(BeeTools.UPDATE, mapOf("surfaceId" to "questions", "data" to Json.parseToJsonElement("""{"/cards/items/q1/busy": "yes"}""")))
        val afterRefused = ada.busy("questions", "q1")
        assertAll(
            { assertEquals(null, opened.isError, "a busy card opens: ${opened.text()}") },
            { assertEquals("true", whileBusy, "busy reads back as written") },
            { assertEquals(null, cleared.isError, "busy clears with false: ${cleared.text()}") },
            { assertEquals("false", afterClear, "the clear reads back") },
            { assertEquals(true, refused.isError, "control: a busy that isn't true or false is refused: ${refused.text()}") },
            { assertEquals("false", afterRefused, "the refused write changed nothing") },
        )
        rig.close()
    }

    /** The `busy` [card] on surface [surfaceId] holds, as `bee_board` reads it back, or null. */
    private suspend fun Session.busy(surfaceId: String, card: String): String? =
        call(BeeTools.BOARD, emptyMap()).json().getValue("open").jsonArray.map { it.jsonObject }
            .single { it.getValue("surfaceId").jsonPrimitive.content == surfaceId }
            .getValue("data").jsonObject["cards"]?.jsonObject?.get("items")?.jsonObject?.get(card)?.jsonObject?.get("busy")
            ?.jsonPrimitive?.toString()

    /** Each open surface's components as `bee_board` returns them, by surface id. */
    private suspend fun Session.components(): Map<String, JsonArray> =
        call(BeeTools.BOARD, emptyMap()).json().getValue("open").jsonArray.map { it.jsonObject }
            .associate { it.getValue("surfaceId").jsonPrimitive.content to it.getValue("components").jsonArray }

    private fun JsonArray.byId(): Map<String, JsonObject> = associate { it.jsonObject.getValue("id").jsonPrimitive.content to it.jsonObject }

    private companion object {
        val BOARD = """[{"id":"root","component":"Board","columns":{"@path":"/columns"},"cards":{"@path":"/cards"}}]"""

        /**
         * A surface with a binding in every place one can sit: a property, a Button's event context,
         * a function call's argument, a List's template, a Tabs title, and a Poll's three.
         */
        val COMPONENTS = """
            [{"id":"root","component":"Tabs","tabs":[{"title":{"@path":"/now"},"child":"main"},{"title":"Poll","child":"poll"}]},
             {"id":"main","component":"Column","children":["now","idea","send","rows"]},
             {"id":"now","component":"Text","text":{"@call":"formatString","args":{"value":{"@path":"/now"}}}},
             {"id":"idea","component":"TextField","label":"Your idea","value":{"@path":"/idea"}},
             {"id":"send","component":"Button","child":"send_label","action":{"event":{"name":"submit","context":{"idea":{"@path":"/idea"}}}}},
             {"id":"send_label","component":"Text","text":"Send"},
             {"id":"rows","component":"List","children":{"componentId":"row","path":"/rows"}},
             {"id":"row","component":"Text","text":{"@path":"label"}},
             {"id":"poll","component":"Poll","question":{"@path":"/question"},"options":{"@path":"/options"},"answers":{"@path":"/answers"}}]
        """.trimIndent()
    }
}
