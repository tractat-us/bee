package us.tractat.bee.mcp

import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.ClientOptions
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.shared.AbstractTransport
import io.modelcontextprotocol.kotlin.sdk.shared.RequestOptions
import io.modelcontextprotocol.kotlin.sdk.shared.TransportSendOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.JSONRPCMessage
import io.modelcontextprotocol.kotlin.sdk.types.Progress
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The wait tools, driven through an in-process SDK client on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class WaitToolTest {
    private val source = FakeActionSource()

    @Test
    fun returnsARecordWithItsCursor() = runTest {
        source.append("s1", record("first"))
        val client = connect()

        val ready = client.wait(mapOf("surfaceId" to "s1"))
        launch { source.appendAfter(5.seconds, "s1", record("second")) }
        val held = client.wait(mapOf("surfaceId" to "s1", "cursor" to ready.cursor))

        assertAll(
            { assertEquals(record("first"), ready.record) },
            { assertEquals("1", ready.cursor) },
            { assertEquals(false, ready.timedOut) },
            { assertEquals(record("second"), held.record) },
            { assertEquals("2", held.cursor) },
            { assertEquals(5_000L, currentTime) },
        )
    }

    @Test
    fun timesOutWithinTheBoundAndSaysSo() = runTest {
        val client = connect()

        val byDefault = client.wait(mapOf("surfaceId" to "s1"))
        val defaultEndedAt = currentTime
        val chosen = client.wait(mapOf("surfaceId" to "s1", "cursor" to byDefault.cursor, "timeoutSeconds" to 60))

        assertAll(
            { assertEquals(true, byDefault.timedOut) },
            { assertNull(byDefault.record) },
            { assertEquals("0", byDefault.cursor) },
            { assertEquals(45_000L, defaultEndedAt) },
            { assertEquals(true, chosen.timedOut) },
            { assertEquals("0", chosen.cursor) },
            { assertEquals(105_000L, currentTime) },
        )
    }

    @Test
    fun sendsProgressWhileHolding() = runTest {
        val client = connect()
        val progress = mutableListOf<Progress>()
        launch { source.appendAfter(25.seconds, "s1", record("late")) }

        val result = client.wait(mapOf("surfaceId" to "s1")) { progress += it }

        assertAll(
            { assertEquals(record("late"), result.record) },
            { assertEquals(listOf(10.0, 20.0), progress.map { it.progress }) },
            { assertEquals(listOf(45.0, 45.0), progress.map { it.total }) },
        )
    }

    @Test
    fun refusesATimeoutAboveSixtySeconds() = runTest {
        val client = connect()

        val result = client.call(WaitTool.WAIT, mapOf("surfaceId" to "s1", "timeoutSeconds" to 61))

        assertAll(
            { assertEquals(true, result.isError) },
            { assertTrue("60" in result.text(), "the refusal doesn't state the bound: ${result.text()}") },
            { assertEquals(0, source.waits) },
            { assertEquals(0L, currentTime) },
        )
    }

    @Test
    fun refusesMalformedArgumentsByName() = runTest {
        val client = connect()
        val calls = mapOf(
            "zero timeout" to (WaitTool.WAIT to mapOf("surfaceId" to "s1", "timeoutSeconds" to 0)),
            "string timeout" to (WaitTool.WAIT to mapOf("surfaceId" to "s1", "timeoutSeconds" to "30")),
            "object timeout" to (WaitTool.WAIT to mapOf("surfaceId" to "s1", "timeoutSeconds" to buildJsonObject { put("s", 30) })),
            "number cursor" to (WaitTool.WAIT to mapOf("surfaceId" to "s1", "cursor" to 3)),
            "number surface" to (WaitTool.WAIT to mapOf("surfaceId" to 7)),
            "number since" to (WaitTool.LIST to mapOf("surfaceId" to "s1", "since" to 1)),
        )

        val messages = calls.mapValues { (_, call) -> client.call(call.first, call.second) }

        assertAll(
            *messages.map { (case, result) -> { assertEquals(true, result.isError, "$case: ${result.text()}") } }.toTypedArray(),
            { assertTrue("timeoutSeconds" in messages.getValue("zero timeout").text()) },
            { assertTrue("timeoutSeconds" in messages.getValue("string timeout").text()) },
            { assertTrue("timeoutSeconds" in messages.getValue("object timeout").text()) },
            { assertTrue("cursor" in messages.getValue("number cursor").text()) },
            { assertTrue("surfaceId" in messages.getValue("number surface").text()) },
            { assertTrue("since" in messages.getValue("number since").text()) },
            { assertEquals(0, source.waits) },
            { assertEquals(0L, currentTime) },
        )
    }

    @Test
    fun listReadsWithoutBlocking() = runTest {
        source.append("s1", record("a"))
        source.append("s1", record("b"))
        val client = connect()

        val all = client.call(WaitTool.LIST, mapOf("surfaceId" to "s1")).page()
        val since = client.call(WaitTool.LIST, mapOf("surfaceId" to "s1", "since" to all.second)).page()
        val fromOne = client.call(WaitTool.LIST, mapOf("surfaceId" to "s1", "since" to "1")).page()
        val empty = client.call(WaitTool.LIST, mapOf("surfaceId" to "s2")).page()

        assertAll(
            { assertEquals(listOf(record("a"), record("b")), all.first) },
            { assertEquals("2", all.second) },
            { assertEquals(emptyList(), since.first) },
            { assertEquals("2", since.second) },
            { assertEquals(listOf(record("b")), fromOne.first) },
            { assertEquals(emptyList(), empty.first) },
            { assertEquals(0L, currentTime) },
        )
    }

    /** Without surfaceId, a wait and a list read the whole board; with it, that one surface still. */
    @Test
    fun omittingTheSurfaceReadsTheWholeBoard() = runTest {
        source.append("poll", record("vote"))
        val client = connect()

        launch { source.appendAfter(5.seconds, "kanban", record("drag")) }
        val first = client.wait(emptyMap())
        val second = client.wait(mapOf("cursor" to first.cursor))
        val listed = client.call(WaitTool.LIST, emptyMap()).page()
        val onePoll = client.call(WaitTool.LIST, mapOf("surfaceId" to "poll")).page()

        assertAll(
            { assertEquals(record("vote"), first.record) },
            { assertEquals(record("drag"), second.record, "the wait took in the other surface's record") },
            { assertEquals(listOf(record("vote"), record("drag")), listed.first) },
            { assertEquals(listOf(record("vote")), onePoll.first, "control: a surfaceId still narrows the list") },
            {
                assertEquals(
                    listOf(ActionScope.Board, ActionScope.Board, ActionScope.Board, ActionScope.Surface("poll")),
                    source.scopes,
                )
            },
        )
    }

    /** A blank surfaceId reads the session's own surfaces, as an absent one does, not a surface named `""`. */
    @Test
    fun aBlankSurfaceReadsTheBoardScope() = runTest {
        source.append("poll", record("vote"))
        val client = connect()

        client.wait(mapOf("surfaceId" to ""))
        client.call(WaitTool.LIST, mapOf("surfaceId" to "  ")).page()

        assertEquals(listOf<ActionScope>(ActionScope.Board, ActionScope.Board), source.scopes)
    }

    /**
     * surfaceIds names several surfaces, one of them reads as surfaceId does, and surfaceId joins
     * the set; a surfaceIds that isn't an array of strings is refused before the source is asked.
     */
    @Test
    fun surfaceIdsNameTheSurfacesAWaitOrListReads() = runTest {
        val client = connect()
        fun ids(vararg id: String) = JsonArray(id.map(::JsonPrimitive))

        client.wait(mapOf("surfaceIds" to ids("poll", "kanban"), "timeoutSeconds" to 1))
        client.call(WaitTool.LIST, mapOf("surfaceIds" to ids("poll", ""))).page()
        client.call(WaitTool.LIST, mapOf("surfaceId" to "chat", "surfaceIds" to ids("poll"))).page()
        val notArray = client.call(WaitTool.LIST, mapOf("surfaceIds" to "poll"))
        val notStrings = client.call(WaitTool.WAIT, mapOf("surfaceIds" to JsonArray(listOf(JsonPrimitive(1)))))

        assertAll(
            {
                assertEquals(
                    listOf(ActionScope.Surfaces(setOf("poll", "kanban")), ActionScope.Surface("poll"), ActionScope.Surfaces(setOf("chat", "poll"))),
                    source.scopes,
                )
            },
            { assertEquals(true, notArray.isError, "a string is refused: ${notArray.text()}") },
            { assertEquals(true, notStrings.isError, "an array of numbers is refused: ${notStrings.text()}") },
        )
    }

    /**
     * `bee_list_actions` takes its cursor as `cursor`, the name `bee_wait_action` uses, as well as
     * `since` (bee#351); both at once is refused, rather than one silently winning.
     */
    @Test
    fun listTakesCursorAsSince() = runTest {
        source.append("s1", record("a"))
        source.append("s1", record("b"))
        val client = connect()

        val since = client.call(WaitTool.LIST, mapOf("surfaceId" to "s1", "since" to "1")).page()
        val cursor = client.call(WaitTool.LIST, mapOf("surfaceId" to "s1", "cursor" to "1")).page()
        val both = client.call(WaitTool.LIST, mapOf("surfaceId" to "s1", "cursor" to "1", "since" to "1"))

        assertAll(
            { assertEquals(listOf(record("b")), since.first, "since reads after the cursor") },
            { assertEquals(since, cursor, "cursor reads as since does") },
            { assertTrue(both.isError == true && "cursor" in both.text() && "since" in both.text(), "both at once is refused: ${both.text()}") },
        )
    }

    private suspend fun TestScope.connect(): Client {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val server = Server(
            Implementation("bee", "test"),
            ServerOptions(
                capabilities = ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = false)),
                handlerCoroutineContext = dispatcher,
            ),
        )
        WaitTool.register(server, source, progressEvery = 10.seconds)
        val (clientSide, serverSide) = LinkedTransport.pair()
        server.createSession(serverSide)
        return Client(Implementation("test", "test"), ClientOptions(handlerCoroutineContext = dispatcher))
            .also { it.connect(clientSide) }
    }

    private suspend fun Client.call(
        name: String,
        arguments: Map<String, Any?>,
        onProgress: ((Progress) -> Unit)? = null,
    ): CallToolResult = callTool(name, arguments, options = RequestOptions(onProgress = onProgress, timeout = 5.minutes))

    private suspend fun Client.wait(arguments: Map<String, Any?>, onProgress: ((Progress) -> Unit)? = null): Waited {
        val result = call(WaitTool.WAIT, arguments, onProgress)
        check(result.isError != true) { "the wait was refused: ${result.text()}" }
        val json = checkNotNull(result.structuredContent)
        return Waited(
            record = json["record"] as JsonObject?,
            timedOut = json.getValue("timedOut").jsonPrimitive.boolean,
            cursor = json.getValue("cursor").jsonPrimitive.content,
        )
    }

    private fun CallToolResult.text(): String = content.filterIsInstance<TextContent>().joinToString { it.text }

    /** A list result's records and cursor. */
    private fun CallToolResult.page(): Pair<List<JsonObject>, String> {
        val json = checkNotNull(structuredContent) { "no structured result: ${text()}" }
        return json.getValue("records").jsonArray.map { it as JsonObject } to json.getValue("cursor").jsonPrimitive.content
    }

    private fun record(label: String): JsonObject = buildJsonObject { put("name", label) }

    private data class Waited(val record: JsonObject?, val timedOut: Boolean, val cursor: String)
}

/** Records in arrival order, with the cursor as the count of records seen in the scope. */
private class FakeActionSource : ActionSource {
    private val records = MutableStateFlow(listOf<Pair<String, JsonObject>>())
    var waits = 0
        private set

    /** Every scope a wait or a list was asked for, in order. */
    val scopes = mutableListOf<ActionScope>()

    fun append(surfaceId: String, record: JsonObject) = records.update { it + (surfaceId to record) }

    suspend fun appendAfter(delay: Duration, surfaceId: String, record: JsonObject) {
        kotlinx.coroutines.delay(delay)
        append(surfaceId, record)
    }

    private fun List<Pair<String, JsonObject>>.inScope(scope: ActionScope): List<JsonObject> = when (scope) {
        is ActionScope.Surface -> filter { it.first == scope.id }.map { it.second }
        is ActionScope.Surfaces -> filter { it.first in scope.ids }.map { it.second }
        ActionScope.Board -> map { it.second }
    }

    override suspend fun next(scope: ActionScope, cursor: String?, timeout: Duration): WaitResult {
        waits++
        scopes += scope
        val seen = cursor?.toInt() ?: 0
        val record = withTimeoutOrNull(timeout) {
            records.first { it.inScope(scope).size > seen }.inScope(scope)[seen]
        }
        return when (record) {
            null -> WaitResult(record = null, timedOut = true, cursor = seen.toString())
            else -> WaitResult(record = record, timedOut = false, cursor = (seen + 1).toString())
        }
    }

    override suspend fun list(scope: ActionScope, since: String?): ActionPage {
        scopes += scope
        val all = records.value.inScope(scope)
        return ActionPage(all.drop(since?.toInt() ?: 0), cursor = all.size.toString())
    }
}

/** One end of an in-process transport pair: what one end sends, the other receives. */
internal class LinkedTransport : AbstractTransport() {
    private lateinit var peer: LinkedTransport

    override suspend fun start() = Unit

    override suspend fun send(message: JSONRPCMessage, options: TransportSendOptions?) = peer.receive(message)

    override suspend fun close() {
        invokeOnCloseCallback()
        peer.invokeOnCloseCallback()
    }

    private suspend fun receive(message: JSONRPCMessage) = _onMessage(message)

    companion object {
        fun pair(): Pair<LinkedTransport, LinkedTransport> {
            val a = LinkedTransport()
            val b = LinkedTransport()
            a.peer = b
            b.peer = a
            return a to b
        }
    }
}
