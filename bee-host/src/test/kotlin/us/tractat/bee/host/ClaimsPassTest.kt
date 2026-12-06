package us.tractat.bee.host

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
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
import us.tractat.bee.core.BoardPin
import us.tractat.bee.core.ClaimsConnection
import us.tractat.bee.core.ClaimsLink
import us.tractat.bee.core.HostAddress
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.identity.GrantAuthority
import us.tractat.kuilt.identity.GrantScope
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.raft.NodeId
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.test.assertAll
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The claims room on a real [BeeHost] is built on the host's own [HostIdentity] (bee#290): it signs
 * its passes with [HostIdentity.keys], which outlive a restart, and checks a pass back in against
 * [HostIdentity.revocations]. [HostIdentityTest] proves what a restart and `--forget-devices` do to
 * the key and the revocations; this proves the room reads the same ones.
 */
class ClaimsPassTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = Files.createTempDirectory("w290-claims-pass-")
    private val http = HttpClient(CIO) { install(WebSockets) }
    private val clock = { Clock.System.now() }

    @AfterTest
    fun stop() {
        http.close()
        scope.cancel()
        dir.toFile().deleteRecursively()
    }

    @Test
    fun theClaimsRoomSignsItsPassWithTheKeyTheHostKeepsAcrossARestart() = runBlocking {
        val device = InMemoryDeviceKeyStore()
        val first = BeeHost.start(scope, HostConfig(port = 0, dataDir = dir))
        val (pass, firstKey) = try {
            freshPassFrom(first, device) to first.identity.keys.deviceKey().id
        } finally {
            first.close()
        }
        val restarted = BeeHost.start(scope, HostConfig(port = 0, dataDir = dir))
        val restartedKey = try {
            restarted.identity.keys.deviceKey().id
        } finally {
            restarted.close()
        }
        val deviceKey = device.deviceKey().id
        assertAll(
            { assertEquals(GrantSubject.Key(deviceKey), pass.subject, "rig: the pass names the device that dialled") },
            { assertEquals(GrantAuthority.Key(firstKey), pass.issuer, "the claims room signs with the host's own key") },
            { assertEquals(pass.issuer.signer, restartedKey, "the restarted host holds the key that signed it") },
        )
    }

    /**
     * A device holding a pass the host signed for any of its rooms comes back on it as itself, and the
     * room hands it a fresh pass on the same terms. Once [HostIdentity.revocations] revokes the device,
     * the room treats it as a newcomer instead, and its policy's pass is for that one room. So the
     * scope of the fresh pass tells which list the room checked: the host's, or one of its own.
     */
    @Test
    fun theClaimsRoomChecksAPassAgainstTheHostsRevocations() = runBlocking {
        val host = BeeHost.start(scope, HostConfig(port = 0, dataDir = dir))
        try {
            val device = InMemoryDeviceKeyStore()
            val subject = device.deviceKey().id
            val issuedAt = clock().toEpochMilliseconds()
            device.keepGrant(Grant.issue(host.identity.keys.deviceKey(), subject, GrantScope.AnyRoomOfIssuer, issuedAt, Grant.NO_EXPIRY))

            val beforeRevoking = freshPassFrom(host, device)
            val cutoff = maxOf(clock().toEpochMilliseconds(), device.grants().maxOf { it.issuedAt }) + 1
            host.identity.revocations.revoke(subject, cutoff)
            val afterRevoking = freshPassFrom(host, device)

            assertAll(
                { assertEquals(GrantScope.AnyRoomOfIssuer, beforeRevoking.scope, "rig: the device came back as itself on its pass") },
                { assertIs<GrantScope.Room>(afterRevoking.scope, "revoked, it is a newcomer, given a pass for one room") },
            )
        } finally {
            host.close()
        }
    }

    /**
     * Dials [host]'s claims room from loopback as [device], and returns the pass its `Welcome` carried:
     * the first one [device] keeps that it didn't hold before the dial.
     */
    private suspend fun freshPassFrom(host: BeeHost, device: DeviceKeyStore): Grant {
        val held = device.grants().map { it.id.toList() }.toSet()
        val dialer = Job(scope.coroutineContext[Job])
        val dialScope = CoroutineScope(scope.coroutineContext + dialer)
        val address = HostAddress.parse("http://127.0.0.1:${host.port}/")
        try {
            val claims = ClaimsConnection(
                scope = dialScope,
                nextNode = { NodeId("w290-${Random.Default.nextLong().toULong()}") },
                open = { node, linkScope -> ClaimsLink.overWebSocket(node, http, address, BoardPin.to(host.boardId), linkScope, device, ActAs.Device, clock, Random.Default) },
                onFailure = { },
                retryDelay = { 200.milliseconds },
            )
            return withTimeout(TIMEOUT) {
                claims.link.filterNotNull().first()
                // The room keeps its Welcome's pass as it admits the link; a link proves itself later.
                var fresh = device.grants().filter { it.id.toList() !in held }
                while (fresh.isEmpty()) {
                    delay(20.milliseconds)
                    fresh = device.grants().filter { it.id.toList() !in held }
                }
                fresh.single()
            }
        } finally {
            dialer.cancelAndJoin()
        }
    }

    private companion object {
        val TIMEOUT = 15.seconds
    }
}
