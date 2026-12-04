package us.tractat.bee.mcp

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import us.tractat.bee.a2ui.A2uiAction
import us.tractat.bee.a2ui.NotionActions
import us.tractat.bee.a2ui.NotionEdit
import us.tractat.bee.a2ui.toSurfaceView
import us.tractat.bee.core.BoardClient
import us.tractat.bee.core.BoardState
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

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

    /**
     * A holder keeps a surface's spec in a file: it reads the live surface with `bee_board`, after a
     * person dragged a card, answered the Poll and sent a Chat message, and saves what it read as the
     * spec. Redrawing in place from that spec, the read-back's components and each top-level data key
     * as written, changes nothing: the card stays where it was dragged, and the Poll's options and the
     * Chat's messages, which the board reads back under data, are taken as the entries the surface
     * already holds, so none is appended twice. The Board and Poll alone reopen as a new surface the
     * same way, but without the person's answer: an answer is a person's own, so a session never
     * writes one for anyone else, and a new surface starts with nobody's. The Chat's messages don't
     * reopen at all: a message there is a person's, and a session never posts as anyone else (bee#214).
     */
    @Test
    fun aSurfaceReadBackAfterADragRedrawsFromItsSavedSpecUnchanged() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val ada = rig.session("ada")
        val browser = rig.browser()
        val opened = ada.call(
            BeeTools.OPEN,
            mapOf(
                "surfaceId" to "plan",
                "title" to "Plan",
                "components" to Json.parseToJsonElement(PLAN).jsonArray,
                "data" to Json.parseToJsonElement(PLAN_DATA),
                "append" to Json.parseToJsonElement("""{"/question":["Which first?"],"/options":["SSO","Passkeys"]}"""),
            ),
        )
        val posted = ada.call(BeeTools.UPDATE, mapOf("surfaceId" to "plan", "append" to Json.parseToJsonElement("""{"/messages":[{"text":"Morning"}]}""")))
        browser.state.first { messages(it).size == 1 }
        browser.act("plan", "board", NotionActions.DROP, "card" to "c1", "column" to "done")
        browser.act("plan", "poll", NotionActions.ANSWER, "option" to "SSO")
        browser.act("plan", "chat", NotionActions.SEND, "id" to "m1", "text" to "Hi all")
        // One page wrote all three, in order, so the last one arriving means the others have.
        ada.client.state.first { messages(it).size == 2 }

        val spec = ada.surface("plan")
        val components = spec.getValue("components").jsonArray
        val data = spec.getValue("data").jsonObject
        val redrawn = ada.call(
            BeeTools.UPDATE,
            mapOf("surfaceId" to "plan", "components" to components, "data" to JsonObject(data.mapKeys { "/${it.key}" })),
        )
        val after = ada.surface("plan")
        val withoutChat = JsonObject(data - "messages")
        val reopened = ada.call(
            BeeTools.OPEN,
            mapOf("surfaceId" to "plan_again", "title" to "Plan", "components" to components, "data" to withoutChat),
        )
        val again = ada.board()["plan_again"]
        assertAll(
            { assertEquals(null, opened.isError, "the spec opens: ${opened.text()}") },
            { assertEquals(null, posted.isError, "the session posts: ${posted.text()}") },
            { assertEquals(JsonPrimitive("done"), data["cards"]?.jsonObject?.get("items")?.jsonObject?.get("c1")?.jsonObject?.get("column"), "the read-back holds the drag: $data") },
            { assertEquals(2, (data["messages"] as? JsonArray)?.size, "the read-back holds both messages: $data") },
            { assertEquals(null, redrawn.isError, "the read-back redraws the surface in place as it is: ${redrawn.text()}") },
            { assertEquals(components, after["components"], "the redraw leaves the components as they were") },
            { assertEquals(data, after["data"], "the redraw leaves the data as it was: the card's column, each option and message once") },
            { assertEquals(null, reopened.isError, "the read-back Board and Poll reopen as a new surface: ${reopened.text()}") },
            { assertEquals(components, again?.get("components"), "the reopened surface has the same components") },
            { assertEquals(JsonPrimitive("SSO"), data["answers"]?.jsonObject?.get("human:iain"), "the read-back holds the answer: $data") },
            {
                assertEquals(
                    JsonObject(withoutChat + ("answers" to JsonObject(emptyMap()))),
                    again?.get("data"),
                    "the reopened surface has the card's column and the options, but not the person's answer",
                )
            },
        )
        rig.close()
    }

    /**
     * A person's Poll answer is theirs alone (bee#214's rule for Chat): a session redrawing from a
     * read-back taken before the person changed their answer leaves the newer answer, and a session
     * writing another peer's answer key outright writes nothing there. Its own key it may write.
     * Control: the stale read-back does hold the older answer, so the redraw had it to write.
     */
    @Test
    fun aRedrawFromAStaleReadBackLeavesAPersonsNewerAnswer() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val ada = rig.session("ada")
        val browser = rig.browser()
        val components = Json.parseToJsonElement(POLL).jsonArray
        val opened = ada.call(
            BeeTools.OPEN,
            mapOf(
                "surfaceId" to "pick",
                "title" to "Pick",
                "components" to components,
                "data" to Json.parseToJsonElement("""{"answers":{}}"""),
                "append" to Json.parseToJsonElement("""{"/question":["Which?"],"/options":[{"id":"a","label":"Alpha"},{"id":"b","label":"Beta"}]}"""),
            ),
        )
        browser.state.first { it.surfaceDoc("pick") != null }
        browser.act("pick", "root", NotionActions.ANSWER, "option" to "a")
        ada.client.state.first { answers(it, "pick")["human:iain"] == JsonPrimitive("a") }
        val stale = ada.surface("pick").getValue("data").jsonObject
        browser.act("pick", "root", NotionActions.ANSWER, "option" to "b")
        ada.client.state.first { answers(it, "pick")["human:iain"] == JsonPrimitive("b") }

        val redrawn = ada.call(
            BeeTools.UPDATE,
            mapOf("surfaceId" to "pick", "components" to components, "data" to JsonObject(stale.mapKeys { "/${it.key}" })),
        )
        val afterRedraw = ada.surface("pick").getValue("data").jsonObject["answers"]
        val direct = ada.call(BeeTools.UPDATE, mapOf("surfaceId" to "pick", "data" to Json.parseToJsonElement("""{"/answers/human:iain":"a"}""")))
        val afterDirect = ada.surface("pick").getValue("data").jsonObject["answers"]
        val own = ada.bridge.self.toString()
        val ownAnswer = ada.call(BeeTools.UPDATE, mapOf("surfaceId" to "pick", "data" to JsonObject(mapOf("/answers" to JsonObject(mapOf(own to JsonPrimitive("a")))))))
        val afterOwn = ada.surface("pick").getValue("data").jsonObject["answers"]?.jsonObject
        assertAll(
            { assertEquals(null, opened.isError, "the poll opens: ${opened.text()}") },
            { assertEquals(JsonPrimitive("a"), stale["answers"]?.jsonObject?.get("human:iain"), "control: the stale read-back holds the older answer: $stale") },
            { assertEquals(null, redrawn.isError, "the stale read-back still redraws: ${redrawn.text()}") },
            { assertEquals(JsonObject(mapOf("human:iain" to JsonPrimitive("b"))), afterRedraw, "the redraw leaves the person's newer answer") },
            { assertEquals(null, direct.isError, "a write to another peer's answer is passed over, not refused: ${direct.text()}") },
            { assertEquals(JsonObject(mapOf("human:iain" to JsonPrimitive("b"))), afterDirect, "a session never writes another peer's answer") },
            { assertEquals(null, ownAnswer.isError, "the session answers as itself: ${ownAnswer.text()}") },
            { assertEquals(JsonPrimitive("a"), afterOwn?.get(own), "the session's own answer is written: $afterOwn") },
            { assertEquals(JsonPrimitive("b"), afterOwn?.get("human:iain"), "beside the person's, untouched: $afterOwn") },
        )
        rig.close()
    }

    /**
     * A Poll option is an appended entry, never rewritten: a read-back that names a held option's id
     * with another label is refused, as a Chat refuses a message it doesn't hold, rather than
     * appended as a second option with the same id. Control: the same options as held are passed
     * over without error, so the refusal is the relabel's.
     */
    @Test
    fun aRelabelledPollOptionIsRefusedAndChangesNothing() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val ada = rig.session("ada")
        val opened = ada.call(
            BeeTools.OPEN,
            mapOf(
                "surfaceId" to "pick",
                "title" to "Pick",
                "components" to Json.parseToJsonElement(POLL).jsonArray,
                "data" to Json.parseToJsonElement("""{"answers":{}}"""),
                "append" to Json.parseToJsonElement("""{"/question":["Which?"],"/options":[{"id":"a","label":"Alpha"},{"id":"b","label":"Beta"}]}"""),
            ),
        )
        val held = ada.surface("pick").getValue("data").jsonObject.getValue("options")
        val same = ada.call(BeeTools.UPDATE, mapOf("surfaceId" to "pick", "data" to JsonObject(mapOf("/options" to held))))
        val relabel = ada.call(
            BeeTools.UPDATE,
            mapOf("surfaceId" to "pick", "data" to Json.parseToJsonElement("""{"/options":[{"id":"a","label":"Alpha 2"},{"id":"b","label":"Beta"}]}""")),
        )
        val after = ada.surface("pick").getValue("data").jsonObject["options"]
        assertAll(
            { assertEquals(null, opened.isError, "the poll opens: ${opened.text()}") },
            { assertEquals(null, same.isError, "control: the options as held pass: ${same.text()}") },
            { assertEquals(true, relabel.isError, "a relabelled option is refused: ${relabel.text()}") },
            { assertEquals(held, after, "the refused relabel changes nothing") },
        )
        rig.close()
    }

    private fun answers(state: BoardState, surfaceId: String): JsonObject =
        state.surfaceDoc(surfaceId)?.toSurfaceView(surfaceId)?.data?.get("answers") as? JsonObject ?: JsonObject(emptyMap())

    /** The `busy` [card] on surface [surfaceId] holds, as `bee_board` reads it back, or null. */
    private suspend fun Session.busy(surfaceId: String, card: String): String? =
        call(BeeTools.BOARD, emptyMap()).json().getValue("open").jsonArray.map { it.jsonObject }
            .single { it.getValue("surfaceId").jsonPrimitive.content == surfaceId }
            .getValue("data").jsonObject["cards"]?.jsonObject?.get("items")?.jsonObject?.get(card)?.jsonObject?.get("busy")
            ?.jsonPrimitive?.toString()

    private fun messages(state: BoardState): JsonArray =
        state.surfaceDoc("plan")?.toSurfaceView("plan")?.data?.get("messages") as? JsonArray ?: JsonArray(emptyList())

    /** A person's [name] action on [componentId] of [surfaceId], with [context], written as the page writes it. */
    private suspend fun BoardClient.act(surfaceId: String, componentId: String, name: String, vararg context: Pair<String, String>) = mutate { state ->
        val view = state.surfaceDoc(surfaceId)!!.toSurfaceView(surfaceId)
        val action = A2uiAction(name, surfaceId, componentId, "", JsonObject(context.associate { it.first to JsonPrimitive(it.second) }))
        when (val edit = NotionActions.edit(view, action, "human:iain", Instant.fromEpochMilliseconds(0)).also { require(it.size <= 1) { "$name on $componentId makes ${it.size} edits" } }.singleOrNull()) {
            is NotionEdit.Write -> state.updateData(ReplicaId("web-iain"), surfaceId, edit.path, edit.value)
            is NotionEdit.Append -> state.appendEntry(ReplicaId("web-iain"), surfaceId, edit.path, edit.value)
            null -> error("$name on $componentId edits nothing")
        }
    }

    /** Each open surface as `bee_board` returns it, by surface id. */
    private suspend fun Session.board(): Map<String, JsonObject> =
        call(BeeTools.BOARD, emptyMap()).json().getValue("open").jsonArray.map { it.jsonObject }
            .associateBy { it.getValue("surfaceId").jsonPrimitive.content }

    private suspend fun Session.surface(surfaceId: String): JsonObject = board().getValue(surfaceId)

    /** Each open surface's components as `bee_board` returns them, by surface id. */
    private suspend fun Session.components(): Map<String, JsonArray> =
        call(BeeTools.BOARD, emptyMap()).json().getValue("open").jsonArray.map { it.jsonObject }
            .associate { it.getValue("surfaceId").jsonPrimitive.content to it.getValue("components").jsonArray }

    private fun JsonArray.byId(): Map<String, JsonObject> = associate { it.jsonObject.getValue("id").jsonPrimitive.content to it.jsonObject }

    private companion object {
        val BOARD = """[{"id":"root","component":"Board","columns":{"@path":"/columns"},"cards":{"@path":"/cards"}}]"""

        val POLL = """[{"id":"root","component":"Poll","question":{"@path":"/question"},"options":{"@path":"/options"},"answers":{"@path":"/answers"}}]"""

        /** A Board, a Poll and a Chat: the three Notions whose data people change on the board. */
        val PLAN = """
            [{"id":"root","component":"Column","children":["board","poll","chat"]},
             {"id":"board","component":"Board","columns":{"@path":"/columns"},"cards":{"@path":"/cards"}},
             {"id":"poll","component":"Poll","question":{"@path":"/question"},"options":{"@path":"/options"},"answers":{"@path":"/answers"}},
             {"id":"chat","component":"Chat","messages":{"@path":"/messages"}}]
        """.trimIndent()

        val PLAN_DATA = """
            {"columns":{"items":{"todo":{"title":"To do"},"done":{"title":"Done"}},"order":["todo","done"]},
             "cards":{"items":{"c1":{"label":"Draft the API","column":"todo"},"c2":{"label":"Ship it","column":"todo"}},"order":["c1","c2"]},
             "answers":{}}
        """.trimIndent()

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
