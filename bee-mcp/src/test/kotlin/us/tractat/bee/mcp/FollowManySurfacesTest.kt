package us.tractat.bee.mcp

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import us.tractat.bee.a2ui.NOTIONS_CATALOG_ID
import us.tractat.bee.core.ClaimStatus
import us.tractat.bee.core.PairingSurfaces
import us.tractat.bee.core.PeerIdentity
import us.tractat.bee.core.SurfaceMeta
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.test.assertAll
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * `bee_wait_action` and `bee_list_actions` with `surfaceIds`: one wait loop follows several surfaces
 * the session didn't open, as a session following a presenter's board does when the board holds a
 * talk surface and a Questions surface. It takes only the surfaces it names, so another session's
 * own surface stays that session's.
 */
class FollowManySurfacesTest {
    private val iain = ReplicaId("web-iain")

    /**
     * A follower names two surfaces a session that has since gone opened. A wait already holding
     * wakes on a click on the second; two more clicks, one on each, come back from the same loop
     * in the order they were made; each is claimed once, and held by the follower under the token
     * it returned. A click on a surface another live session opened, not named, stays out of the
     * loop and reaches that session's own board-wide wait.
     */
    @Test
    fun oneWaitLoopFollowsTwoSurfacesTheSessionDidNotOpen() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val follower = rig.session("follower")
        val bo = rig.session("bo")
        val browser = rig.browser()
        val drawer = PeerIdentity.agent("drawer", Random(9))
        listOf("talk", "questions").forEach { id -> browser.mutate { it.openSurface(iain, id, meta(drawer), validSurface(), JsonObject(emptyMap())) } }
        bo.call(BeeTools.OPEN, openArgs("bo-work"))
        browser.state.first { s -> listOf("talk", "questions", "bo-work").all { it in s.openSurfaces() } }
        val followed = listOf("talk", "questions")

        val start = follower.follow(followed, since = null)
        val holding = async { follower.waitOn(followed, cursor = start.second) }
        follower.client.state.first { s -> s.latestPresence().any { it.identity == follower.bridge.self && it.waiting } }
        browser.mutate { it.appendRecord(iain, click(it, "questions", "ask")) }
        val first = holding.await()
        browser.mutate { it.appendRecord(iain, click(it, "talk", "next")) }
        browser.mutate { it.appendRecord(iain, click(it, "bo-work", "go")) }
        browser.mutate { it.appendRecord(iain, click(it, "questions", "ask")) }
        follower.client.state.first { it.records().size == 4 }
        val second = follower.waitOn(followed, cursor = first.cursor)
        val third = follower.waitOn(followed, cursor = second.cursor)
        val last = follower.waitOn(followed, cursor = third.cursor, timeoutSeconds = 1)
        val bosOwn = bo.waitOn(surfaceIds = null, cursor = null)

        val returned = listOf(first, second, third).map { it.record() }
        val targets = returned.map { BoardActionSource.target(BoardActionSource.parseRecordId(it.string("recordId"))) }
        val table = rig.voter.table.value
        val claims = targets.map { rig.claimsOf(it) }
        val onFollowed = follower.client.state.value.records().filter { it.second.surfaceId in followed }.map { BoardActionSource.recordId(it.first) }
        assertAll(
            { assertEquals(emptyList(), start.first, "rig: nothing on the followed surfaces yet") },
            { assertEquals(listOf("questions", "talk", "questions"), returned.map { it.string("surfaceId") }, "both surfaces, in the order clicked") },
            { assertEquals(onFollowed, returned.map { it.string("recordId") }, "every record on the followed surfaces, once, in sequence order") },
            { assertTrue(last.timedOut, "nothing else is on the followed surfaces: ${last.record}") },
            { assertEquals(listOf(1, 1, 1), claims, "each record claimed once") },
            {
                assertEquals(
                    returned.map { ClaimStatus.Held(follower.bridge.self, BoardActionSource.parseToken(it.string("token"))) },
                    targets.map { table.status(it) },
                    "each held by the follower under the token it returned",
                )
            },
            { assertEquals("bo-work", bosOwn.record().string("surfaceId"), "another session's own surface stays its own") },
        )
        rig.close()
    }

    /**
     * A list over several surfaces reads their records in sequence order and none from a surface
     * left out; its cursor starts a wait past them, as a follower skips a rehearsal's records.
     */
    @Test
    fun aListOverSeveralSurfacesStartsAWaitPastWhatIsAlreadyThere() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val follower = rig.session("follower")
        val browser = rig.browser()
        val drawer = PeerIdentity.agent("drawer", Random(9))
        listOf("talk", "questions", "other").forEach { id -> browser.mutate { it.openSurface(iain, id, meta(drawer), validSurface(), JsonObject(emptyMap())) } }
        browser.state.first { s -> listOf("talk", "questions", "other").all { it in s.openSurfaces() } }
        listOf("talk", "other", "questions").forEach { surface -> browser.mutate { it.appendRecord(iain, click(it, surface, "go")) } }
        follower.client.state.first { it.records().size == 3 }
        val followed = listOf("talk", "questions")

        val (listed, cursor) = follower.follow(followed, since = null)
        val waited = follower.waitOn(followed, cursor = cursor, timeoutSeconds = 1)
        assertAll(
            { assertEquals(listOf("talk", "questions"), listed, "the named surfaces' records, in order") },
            { assertTrue(waited.timedOut, "a wait from the list's cursor passes over the rehearsal: ${waited.record}") },
        )
        rig.close()
    }

    /** A host's pairing surface among the named ones refuses the whole wait, as one surfaceId naming it does. */
    @Test
    fun aPairingSurfaceAmongTheNamedOnesIsRefused() = runTest(timeout = 120.seconds) {
        val rig = JoinRig(this).apply { start() }
        val follower = rig.session("follower")
        val browser = rig.browser()
        val request = rig.joinRequest()
        browser.state.first { request in it.openSurfaces() }
        follower.client.state.first { it.meta(request) != null }
        val result = follower.call(WaitTool.WAIT, mapOf("surfaceIds" to JsonArray(listOf(JsonPrimitive("talk"), JsonPrimitive(request))), "timeoutSeconds" to 1))
        assertAll(
            { assertTrue(request.startsWith(PairingSurfaces.PREFIX), "rig: a pairing surface") },
            { assertEquals(true, result.isError, "refused: ${result.text()}") },
            { assertTrue(request in result.text(), "the refusal names it: ${result.text()}") },
        )
        rig.close()
    }

    private fun meta(openedBy: PeerIdentity) = SurfaceMeta("The talk", NOTIONS_CATALOG_ID, openedBy, kotlin.time.Instant.fromEpochMilliseconds(0))

    private data class Waited(val record: JsonObject?, val timedOut: Boolean, val cursor: String) {
        fun record(): JsonObject = checkNotNull(record) { "the wait timed out" }
    }

    private fun ids(surfaceIds: List<String>) = JsonArray(surfaceIds.map(::JsonPrimitive))

    /** A list over [surfaceIds]: its records' surfaces, and its cursor. */
    private suspend fun Session.follow(surfaceIds: List<String>, since: String?): Pair<List<String>, String> {
        val result = call(WaitTool.LIST, buildMap { put("surfaceIds", ids(surfaceIds)); since?.let { put("since", it) } })
        check(result.isError != true) { "the list was refused: ${result.text()}" }
        val json = result.json()
        return json.getValue("records").jsonArray.map { it.jsonObject.string("surfaceId") } to json.getValue("cursor").jsonPrimitive.content
    }

    /** A wait over [surfaceIds], or board-wide when null. */
    private suspend fun Session.waitOn(surfaceIds: List<String>?, cursor: String?, timeoutSeconds: Int = 30): Waited {
        val args = buildMap<String, Any?> {
            surfaceIds?.let { put("surfaceIds", ids(it)) }
            cursor?.let { put("cursor", it) }
            put("timeoutSeconds", timeoutSeconds)
        }
        val result = call(WaitTool.WAIT, args)
        check(result.isError != true) { "the wait was refused: ${result.text()}" }
        val json = result.json()
        return Waited(json["record"]?.jsonObject, json.getValue("timedOut").jsonPrimitive.boolean, json.getValue("cursor").jsonPrimitive.content)
    }

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
}
