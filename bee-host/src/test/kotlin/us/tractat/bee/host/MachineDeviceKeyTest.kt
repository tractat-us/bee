package us.tractat.bee.host

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import us.tractat.bee.companion.companionClaims
import us.tractat.bee.core.BoardPin
import us.tractat.bee.core.ClaimsConnection
import us.tractat.bee.core.HostAddress
import us.tractat.bee.mcp.BridgePeer
import us.tractat.bee.mcp.MachineDevice
import us.tractat.bee.mcp.peerHttpClient
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.test.assertAll
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A stdio bridge and the companion dial each claims link with this machine's own key, the one
 * [MachineDevice] keeps in `~/.bee/device`, and with the same key after a restart (bee#291).
 *
 * The signal is the pass the claims room hands each link: kuilt keeps it only in the store of the
 * key the link proved, and only if it names that key. Each link is a room of its own, so each run
 * leaves one more pass. A link on any other key, such as a fresh in-memory one, leaves this
 * machine's store none.
 */
class MachineDeviceKeyTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = Files.createTempDirectory("bee-machine-device-")
    private val home = dir.resolve("home")
    private val http = peerHttpClient()
    private val clock = { Clock.System.now() }

    @AfterTest
    fun stop() {
        http.close()
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    @Test
    fun aStdioBridgeDialsWithThisMachinesKeyAndKeepsItAcrossARestart() = runBlocking {
        provesTheMachinesKeyAcrossTwoRuns { host, run, n ->
            BridgePeer.onThisMachine(home, address(host), "ada", http, run, Random(n), clock).bridge.claims
        }
    }

    @Test
    fun theCompanionDialsWithThisMachinesKeyAndKeepsItAcrossARestart() = runBlocking {
        provesTheMachinesKeyAcrossTwoRuns { host, run, n ->
            companionClaims(home, address(host), BoardPin.to(host.boardId), http, run, clock, Random(n))
        }
    }

    /** The machine's key lives in `~/.bee/device`, never in the host's own data dir. */
    @Test
    fun theMachinesKeyIsNeverUnderTheHostsDataDir() {
        val hostData = HostConfig.fromArgs(emptyList(), home = home, environment = { null }).dataDir
        assertAll(
            { assertEquals(home.resolve(".bee/device"), MachineDevice.directory(home)) },
            { assertFalse(MachineDevice.directory(home).startsWith(hostData), "${MachineDevice.directory(home)} is under $hostData") },
        )
    }

    /**
     * Runs [dial] twice against one host, each run on a scope of its own that ends before the next
     * starts, as two runs of a process. Each run waits for its link, then for this machine's store
     * to hold that link's pass.
     */
    private suspend fun provesTheMachinesKeyAcrossTwoRuns(dial: (BeeHost, CoroutineScope, Int) -> ClaimsConnection) {
        val host = BeeHost.start(scope, HostConfig(port = 0, dataDir = dir.resolve("host")))
        try {
            val afterFirst = run(1) { run -> dial(host, run, 1) }
            val afterSecond = run(2) { run -> dial(host, run, 2) }
            val machine = MachineDevice.keys(home).deviceKey().id
            val hostKey = host.identity.keys.deviceKey().id
            assertAll(
                { assertEquals(1, afterFirst.size, "after the first run, this machine's store holds the pass its link was given: $afterFirst") },
                { assertEquals(2, afterSecond.size, "after the second, one more: $afterSecond") },
                { assertTrue(afterSecond.all { it.subject == machine }, "every pass names this machine's key, ${machine.value}: $afterSecond") },
                { assertTrue(afterSecond.all { it.issuer == hostKey }, "rig: the host's claims room issued each: $afterSecond") },
            )
        } finally {
            host.close()
        }
    }

    /** One run: dials on a fresh scope, waits for the link and for the store's [n]th pass, then ends. */
    private suspend fun run(n: Int, dial: (CoroutineScope) -> ClaimsConnection): List<Grant> {
        val job = Job(scope.coroutineContext[Job])
        val claims = dial(CoroutineScope(scope.coroutineContext + job))
        try {
            withTimeout(TIMEOUT) { claims.link.filterNotNull().first() }
            // Read through a store of its own, as another process would: the room keeps the pass after the Welcome.
            withTimeoutOrNull(TIMEOUT) {
                while (MachineDevice.keys(home).grants().size < n) delay(50.milliseconds)
            }
            return MachineDevice.keys(home).grants()
        } finally {
            claims.close()
            job.cancelAndJoin()
        }
    }

    private fun address(host: BeeHost) = HostAddress.parse("ws://127.0.0.1:${host.port}")

    private companion object {
        val TIMEOUT = 20.seconds
    }
}
