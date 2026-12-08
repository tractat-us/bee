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
import us.tractat.bee.core.DEVICE_APP_ID
import us.tractat.bee.core.HostAddress
import us.tractat.bee.mcp.BridgePeer
import us.tractat.bee.mcp.MachineDevice
import us.tractat.bee.mcp.peerHttpClient
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.identity.GrantAuthority
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.test.assertAll
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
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
 * leaves at least one more pass. A link on any other key, such as a fresh in-memory one, leaves this
 * machine's store none.
 */
class MachineDeviceKeyTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = Files.createTempDirectory("bee-machine-device-")
    private val home = dir.resolve("home")
    private val device = dir.resolve("device")
    private val http = peerHttpClient(HostAddress.parse("ws://127.0.0.1"))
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
            BridgePeer.onThisMachine(device, address(host), "ada", http, run, Random(n), clock).bridge.claims
        }
    }

    @Test
    fun theCompanionDialsWithThisMachinesKeyAndKeepsItAcrossARestart() = runBlocking {
        provesTheMachinesKeyAcrossTwoRuns { host, run, n ->
            companionClaims(device, address(host), BoardPin.to(host.boardId), http, run, clock, Random(n))
        }
    }

    /**
     * The machine's key lives in `~/.bee/device`, never in the host's own data dir, unless
     * `$BEE_DEVICE_DIR` moves it, as the e2e suite does so it never touches the developer's own.
     */
    @Test
    fun theMachinesKeyIsInBeeDeviceUnlessBeeDeviceDirMovesIt() {
        val hostData = HostConfig.fromArgs(emptyList(), home = home, environment = { null }).dataDir
        val unset = MachineDevice.directory({ null }, home)
        val moved = MachineDevice.directory({ name -> device.toString().takeIf { name == MachineDevice.DIR_VARIABLE } }, home)
        assertAll(
            { assertEquals(home.resolve(".bee/device"), unset) },
            { assertFalse(unset.startsWith(hostData), "$unset is under $hostData") },
            { assertEquals(device, moved) },
            { assertEquals("BEE_DEVICE_DIR", MachineDevice.DIR_VARIABLE) },
        )
    }

    /** kuilt makes its directory readable by all; the machine's key and passes are its user's alone. */
    @Test
    fun theMachinesKeyDirectoriesAreOwnerOnly() = runBlocking {
        Files.createDirectories(device.resolve(DEVICE_APP_ID), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxr-xr-x")))
        MachineDevice.keys(device).deviceKey()
        assertAll(
            { assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(device))) },
            { assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(device.resolve(DEVICE_APP_ID)))) },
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
            val afterFirst = run(held = 0) { run -> dial(host, run, 1) }
            val afterSecond = run(held = afterFirst.size) { run -> dial(host, run, 2) }
            val machine = MachineDevice.keys(device).deviceKey().id
            val hostKey = host.identity.keys.deviceKey().id
            assertAll(
                // At least: a link clusterClient re-joins within a run is given another pass.
                { assertTrue(afterFirst.isNotEmpty(), "after the first run, this machine's store holds the pass its link was given: $afterFirst") },
                { assertTrue(afterSecond.size > afterFirst.size, "after the second, more: $afterFirst, then $afterSecond") },
                { assertTrue(afterSecond.all { it.subject == GrantSubject.Key(machine) }, "every pass names this machine's key, ${machine.value}: $afterSecond") },
                { assertTrue(afterSecond.all { it.issuer == GrantAuthority.Key(hostKey) }, "rig: the host's claims room issued each: $afterSecond") },
            )
        } finally {
            host.close()
        }
    }

    /** One run: dials on a fresh scope, waits for the link and for the store to hold more than [held] passes, then ends. */
    private suspend fun run(held: Int, dial: (CoroutineScope) -> ClaimsConnection): List<Grant> {
        val job = Job(scope.coroutineContext[Job])
        val claims = dial(CoroutineScope(scope.coroutineContext + job))
        try {
            withTimeout(TIMEOUT) { claims.link.filterNotNull().first() }
            // Read through a store of its own, as another process would: the room keeps the pass after the Welcome.
            withTimeoutOrNull(TIMEOUT) {
                while (MachineDevice.keys(device).grants().size <= held) delay(50.milliseconds)
            }
            return MachineDevice.keys(device).grants()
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
