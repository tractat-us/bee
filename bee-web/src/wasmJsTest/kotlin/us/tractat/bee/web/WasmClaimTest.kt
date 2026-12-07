package us.tractat.bee.web

import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import us.tractat.bee.core.ClaimOutcome
import us.tractat.bee.core.ClaimTarget
import us.tractat.bee.core.BoardId
import us.tractat.bee.core.BoardPin
import us.tractat.bee.core.ClaimsClient
import us.tractat.bee.core.DEVICE_APP_ID
import us.tractat.bee.core.PeerIdentity
import us.tractat.kuilt.cluster.ClusterEndpoints
import us.tractat.kuilt.cluster.clusterClient
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.platform
import us.tractat.kuilt.raft.ClusterConfig
import us.tractat.kuilt.raft.NodeId
import us.tractat.kuilt.raft.RaftConfig
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.websocket.KtorClientLoom
import us.tractat.kuilt.test.assertAll
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The fixture voter's port, which the build injects with `-Pbee.realsocket.tests=true`; -1 without it. */
private fun fixtureVoterPort(): Int =
    js("(typeof window.__BEE_FIXTURE_VOTER_PORT__ === 'number') ? window.__BEE_FIXTURE_VOTER_PORT__ : -1")

/**
 * Fit check (a), spike 4 Step 1: `clusterClient` over `KtorClientLoom` on the browser's own
 * WebSocket, in wasm, claims through the fixture voter. Skips without the fixture voter.
 */
class WasmClaimTest {
    @Test
    fun browserClaimsThroughTheVoter() = runTest(timeout = 60.seconds) {
        val port = fixtureVoterPort()
        if (port < 0) {
            println("WasmClaimTest skipped: no fixture voter (pass -Pbee.realsocket.tests=true)")
            return@runTest
        }
        // Real time: the claim crosses a real socket, so the test's virtual clock can't drive it.
        withContext(Dispatchers.Default) {
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                // A Raft node id per connection; the claimant is the person, across tabs.
                val node = NodeId("web-" + Random(Clock.System.now().toEpochMilliseconds()).nextLong().toULong().toString(16))
                val by = PeerIdentity.human("wasm-test")
                val loom = KtorClientLoom(HttpClient(Js) { install(WebSockets) }, selfPeerId = PeerId(node.value))
                val cluster = scope.clusterClient(
                    loom = loom,
                    clusterEndpoints = ClusterEndpoints(
                        listOf(WebSocketAdvertisement("ws://127.0.0.1:$port/ws/claims", PeerId("bee-host"), "claims")),
                    ),
                    clientNodeId = node,
                    clusterConfig = ClusterConfig(voters = setOf(NodeId("bee-host")), learners = setOf(node)),
                    raftConfig = RaftConfig(),
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    deviceId = { node.value },
                    actAs = ActAs.Device,
                    clock = { Clock.System.now() },
                )
                val claims = ClaimsClient(cluster, node, { Clock.System.now() }, scope, Random.Default)
                val outcome = withTimeout(30.seconds) { claims.claim(ClaimTarget("record:wasm:${node.value}"), by) }
                println("[claims-spike] wasm: claim latency ${claims.latencies.value}")
                assertIs<ClaimOutcome.Won>(outcome)
            } finally {
                scope.cancel()
            }
        }
    }

    /**
     * The page's own claims, built as the page builds them, act as its persona (bee#302), whose key
     * the origin's store holds (bee#291): the claims room's pass for the link lands in that store,
     * naming the persona or its key, never the device's own. Each link is a room of its own, so it is
     * one pass more than the store held before. Skips without the fixture voter.
     */
    @Test
    fun aPagesClaimsLinkActsAsItsPersona() = runTest(timeout = 60.seconds) {
        val port = fixtureVoterPort()
        if (port < 0) {
            println("WasmClaimTest skipped: no fixture voter (pass -Pbee.realsocket.tests=true)")
            return@runTest
        }
        withContext(Dispatchers.Default) {
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val origin = DeviceKeyStore.platform(DEVICE_APP_ID)
            val held = origin.grants().map { it.id.toList() }.toSet()
            val before = held.size
            try {
                val http = HttpClient(Js) { install(WebSockets) }
                val page = assertNotNull(pagePersona(secureContext = true))
                val claims = claimsConnection(http, BoardPin.to(BoardId.mint()), "ws://127.0.0.1:$port/ws/claims", page.keys, page.actAs, scope) { Clock.System.now() }
                withTimeout(30.seconds) { claims.link.filterNotNull().first() }
                val after = withTimeoutOrNull(10.seconds) {
                    while (origin.grants().size <= before) delay(50.milliseconds)
                    origin.grants()
                }.orEmpty()
                val persona = setOf(GrantSubject.Persona(page.persona.id), GrantSubject.Key(page.persona.key.id))
                val fresh = after.filter { it.id.toList() !in held }
                assertAll(
                    { assertEquals(before + 1, after.size, "the origin's store holds the link's pass: $after") },
                    { assertTrue(fresh.all { it.subject in persona }, "the new pass names the persona: $fresh") },
                )
            } finally {
                scope.cancel()
            }
        }
    }
}
