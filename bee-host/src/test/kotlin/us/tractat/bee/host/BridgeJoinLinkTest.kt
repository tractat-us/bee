package us.tractat.bee.host

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import us.tractat.bee.core.DepartReason
import us.tractat.bee.core.HostAddress
import us.tractat.bee.core.HostTrust
import us.tractat.bee.mcp.BridgePeer
import us.tractat.bee.mcp.MachineDevice
import us.tractat.bee.mcp.peerHttpClient
import us.tractat.kuilt.test.assertAll
import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * A bridge on another machine joins a `--lan` host by the join link its owner hands out
 * (`docs/architecture/transport.md` slice 4): `https://` at the host's LAN address, with the key
 * and the CA's pin. It reaches the board and the claims room over TLS it checks against that pin
 * alone. A machine with no LAN address fails this, saying so ([lanAddress]).
 */
class BridgeJoinLinkTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir: Path = Files.createTempDirectory("w4-bridge-join-")

    @AfterTest
    fun stop() {
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    @Test
    fun aBridgeJoinsALanHostOverTlsByItsJoinLink() = runBlocking<Unit> {
        val config = HostConfig.fromArgs(listOf("--lan", "--port", "0", "--data-dir", dir.resolve("host").toString()), Path.of("/nonexistent")) { null }
        BeeHost.start(scope, config).use { host ->
            val invitation = assertIs<Invitation.Open>(host.invitation)
            val link = invitation.links(host.port, host.pairing.joinKey.value).numeric.single { "//${lanAddress()}:" in it }
            val address = HostAddress.parse(link)
            peerHttpClient(address).use { http ->
                val peer = BridgePeer.join(address, "ada", http, scope, Random(7), { Clock.System.now() }, MachineDevice.keys(dir.resolve("device")))
                peer.start()
                val synced = peer.board.awaitSynced(TIMEOUT)
                val claims = withTimeout(TIMEOUT) { peer.bridge.claims.link.filterNotNull().first() }
                val committed = claims.depart(peer.bridge.self, DepartReason.Left)
                assertAll(
                    { assertIs<HostTrust.Pinned>(address.trust) },
                    { assertTrue(synced, "the bridge's replica synced over wss://") },
                    { assertEquals(host.boardId, peer.pin.board.value, "it learned the host's board over https://") },
                    { assertTrue(committed, "a claim committed through the host's claims room") },
                )
            }
        }
    }

    private companion object {
        val TIMEOUT = 20.seconds
    }
}
