package us.tractat.bee.host.fixtures

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import us.tractat.bee.a2ui.NOTIONS_CATALOG_ID
import us.tractat.bee.a2ui.toSurfaceView
import us.tractat.bee.core.BoardClient
import us.tractat.bee.core.BoardPin
import us.tractat.bee.core.HostAddress
import us.tractat.bee.core.askBoardId
import us.tractat.bee.core.pinnedTo
import us.tractat.bee.core.PeerIdentity
import us.tractat.bee.core.SpokeLoom
import us.tractat.bee.core.SurfaceMeta
import us.tractat.bee.host.BoardRelay
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import java.net.URI
import kotlin.random.Random
import kotlin.system.exitProcess
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.time.TimeSource

/**
 * The Playwright fixture surfaces (e2e/two-browsers.spec.mjs), one per test so no test sees
 * another's edits. Each holds a `TextField` bound to `/note`, a `Text` echoing `/note` (variant
 * `h5`), a caption bound to `/note`'s conflict set, a Press button, and one appended `/options`
 * entry for a basis to name. `malformed` is the exception: a surface no valid writer would write
 * (A11), with a type outside the catalog and a child nobody has, for the page's placeholder.
 */
val E2E_FIXTURES: List<String> =
    listOf("typing", "conflict", "records", "hold", "board-change", MALFORMED) + NOTIONS_FIXTURES

private const val MALFORMED = "malformed"

/**
 * Writes the Playwright fixture surfaces onto a running host through a JVM [BoardClient], as any
 * peer would: the host has no write route. Run as `:bee-host:e2eSeed -Pbee.e2e.host=<url>` from
 * Playwright's globalSetup, which passes `--host <url>`. It seeds every fixture by default, and
 * `--fixture <name>` narrows it to one. `--close` or `--append-option` (NotionsFixtures.kt) seeds
 * nothing, and makes that one change instead.
 *
 * It returns once a second, fresh client reads every seeded surface back from the host, so a test
 * never starts before its fixture is on the board.
 */
fun main(args: Array<String>) {
    val flags = args.toList().chunked(2).associate { it.first() to it.getOrNull(1) }
    val host = requireNotNull(flags["--host"]) { "E2eSeederMain needs --host <url>" }
    val fixtures = flags["--fixture"]?.let { name ->
        require(name in E2E_FIXTURES) { "No fixture $name; there are ${E2E_FIXTURES.joinToString()}" }
        listOf(name)
    } ?: E2E_FIXTURES
    // Ktor's CIO engine leaves non-daemon threads behind, so the process exits explicitly either
    // way: a failed seed must end globalSetup, never hang it.
    @Suppress("TooGenericExceptionCaught")
    try {
        runBlocking { seed(URI(host), fixtures, flags) }
    } catch (failure: Throwable) {
        failure.printStackTrace()
        exitProcess(1)
    }
    exitProcess(0)
}

@OptIn(ExperimentalUuidApi::class)
private suspend fun seed(host: URI, fixtures: List<String>, flags: Map<String, String?>) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http = HttpClient(CIO) { install(WebSockets) }
    val clock = { Clock.System.now() }
    val rendezvous = Rendezvous.Existing(
        WebSocketAdvertisement("ws://${host.host}:${host.port}${BoardRelay.PATH}", PeerId("bee-host"), "board"),
    )
    val board = BoardPin.learnedFrom { http.askBoardId(HostAddress.parse("http://${host.host}:${host.port}")) }
    fun client(author: ReplicaId) =
        BoardClient(author, SpokeLoom(http, Dispatchers.Default, scope, author.value, Random.Default, clock).pinnedTo(board), rendezvous, scope, clock, TimeSource.Monotonic, random = Random.Default)
    try {
        val author = ReplicaId("e2e-seeder-${Uuid.random()}")
        val writer = client(author).apply { connect() }
        withTimeout(30.seconds) { writer.online.first { it } }
        actOnNotion(writer, author, flags, clock())?.let { done ->
            val reader = client(ReplicaId("e2e-reader-${Uuid.random()}")).apply { connect() }
            withTimeout(30.seconds) { reader.state.first(done) }
            println("Made ${flags.keys.joinToString()} on $host")
            reader.close()
            writer.close()
            return
        }
        for (id in fixtures) {
            if (id in NOTIONS_FIXTURES) {
                seedNotion(writer, author, id, clock())
                continue
            }
            // The host is fresh per run, so a surface already there is a mistake, and openSurface
            // refuses it.
            writer.mutate { state ->
                val meta = SurfaceMeta("Fixture $id", NOTIONS_CATALOG_ID, PeerIdentity.human("e2e"), clock())
                val components = if (id == MALFORMED) malformedComponents() else components()
                state.openSurface(author, id, meta, components, buildJsonObject { put("note", "") })
            }
            writer.mutate { it.appendEntry(author, id, "/options", JsonPrimitive("lunch")) }
        }
        val reader = client(ReplicaId("e2e-reader-${Uuid.random()}")).apply { connect() }
        withTimeout(30.seconds) {
            reader.state.first { state ->
                fixtures.all { id ->
                    if (id in NOTIONS_FIXTURES) {
                        notionSeeded(state, id)
                    } else {
                        state.surfaceDoc(id)?.toSurfaceView(id)?.data?.get("options") != null
                    }
                }
            }
        }
        println("Seeded ${fixtures.joinToString()} on $host")
        reader.close()
        writer.close()
    } finally {
        http.close()
        scope.cancel()
    }
}

// Spelled with hyphens on purpose, as a board saved before ids were identifiers (bee#230): typing
// into note-field holds through its focus reports, and a press records press-button, only if the
// page maps the ids the renderer reports back to these.
private fun components(): List<JsonObject> = listOf(
    buildJsonObject {
        put("id", "root")
        put("component", "Column")
        put("children", JsonArray(listOf("note-field", "note-echo", "note-conflicts", "press-button").map(::JsonPrimitive)))
    },
    buildJsonObject {
        put("id", "note-field")
        put("component", "TextField")
        put("label", "Note")
        putJsonObject("value") { put("@path", "/note") }
    },
    buildJsonObject {
        put("id", "note-echo")
        put("component", "Text")
        put("variant", "h5")
        putJsonObject("text") { put("@path", "/note") }
    },
    buildJsonObject {
        put("id", "note-conflicts")
        put("component", "Text")
        put("variant", "caption")
        // The conflict set for /note, published by the driver under its raw pointer, escaped once.
        putJsonObject("text") { put("@path", "/_bee/conflicts/~1note") }
    },
    buildJsonObject {
        put("id", "press-label")
        put("component", "Text")
        put("text", "Press")
    },
    buildJsonObject {
        put("id", "press-button")
        put("component", "Button")
        put("child", "press-label")
        putJsonObject("action") { putJsonObject("event") { put("name", "press") } }
    },
)

private fun malformedComponents(): List<JsonObject> = listOf(
    buildJsonObject {
        put("id", "root")
        put("component", "Column")
        put("children", JsonArray(listOf(JsonPrimitive("banner"), JsonPrimitive("ghost"))))
    },
    buildJsonObject {
        put("id", "banner")
        put("component", "Marquee")
        put("text", "<img src=x onerror=alert(1)>")
    },
)
