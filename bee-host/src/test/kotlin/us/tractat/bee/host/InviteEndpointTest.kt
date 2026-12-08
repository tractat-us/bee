package us.tractat.bee.host

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import us.tractat.bee.core.BoardId
import us.tractat.bee.core.InviteLinks
import us.tractat.bee.core.InviteWire
import us.tractat.kuilt.test.assertAll
import us.tractat.kuilt.websocket.tls.HostCertificateAuthority
import us.tractat.kuilt.websocket.tls.HostNames
import us.tractat.kuilt.websocket.tls.HostTlsIdentity
import us.tractat.kuilt.websocket.tls.LeafLifetime
import us.tractat.kuilt.websocket.tls.PermittedNames
import java.net.InetAddress
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * The join link at [InviteLinks.PATH], on the host's real endpoints in memory ([mountEndpoints]),
 * mounted as [LanKeyGateTest] mounts them: each call names the peer it comes from in [TEST_PEER],
 * read through an injected [PeerAddress], and arrives at loopback or at the laptop's [LAPTOP] on [PORT].
 */
class InviteEndpointTest {
    private val pairing = Pairing({ Clock.System.now() }, SecureSecrets(SecureRandom()), memoryKeys())

    private fun host(invitation: Invitation, test: suspend (HttpClient) -> Unit) = testApplication {
        application {
            val desk = PairingDesk(pairing, CompletableDeferred(), Pairing.DWELL, { Clock.System.now() }, Admitters.WHOEVER_COMES)
            mountEndpoints(BoardId.mint(), pairing, SiteRule(setOf(LAN_NAME)), TEST_PEERS, TEST_ARRIVALS, desk, invitation, memoryProofs())
        }
        test(client)
    }

    private suspend fun HttpClient.invite(peer: String): HttpResponse {
        val arrival = arrivalOf(peer)
        return get(InviteLinks.PATH) {
            header(TEST_PEER, peer)
            header(HttpHeaders.Host, "${arrival.address}:${arrival.port}")
        }
    }

    @Test
    fun aLoopbackCallerOnAnUnencryptedHostGetsTheJoinLinkAtEachAddressAndItsName() = host(Invitation.Unencrypted(LAN_NAME) { listOf(LAPTOP, OTHER_ADDRESS) }) { client ->
        val response = client.invite(LOOPBACK)
        val links = Json.decodeFromString(InviteLinks.serializer(), response.bodyAsText())
        val key = pairing.joinKey.value
        assertAll(
            { assertEquals(HttpStatusCode.OK, response.status) },
            { assertEquals(listOf("http://$LAPTOP:$PORT/?k=$key", "http://$OTHER_ADDRESS:$PORT/?k=$key"), links.numeric) },
            { assertEquals("http://$LAN_NAME:$PORT/?k=$key", links.named) },
            { assertEquals(links.numeric.first(), links.primary) },
            { assertTrue(pairing.admits(links.primary.substringAfter("?k=")), "the link's key is one the host admits") },
            { assertEquals("no-store", response.headers[HttpHeaders.CacheControl]) },
        )
    }

    @Test
    fun aCallerOffTheMachineIsRefusedAndGetsNoKey() = host(Invitation.Unencrypted(LAN_NAME) { listOf(LAPTOP) }) { client ->
        val response = client.invite(LAN_DEVICE)
        val body = response.bodyAsText()
        assertAll(
            { assertEquals(HttpStatusCode.Forbidden, response.status) },
            { assertFalse(pairing.joinKey.value in body) },
            { assertEquals("not-the-owners-page", refusedOf(body), "why, as the page reads it") },
        )
    }

    /** A keyed page is a viewer's, even on this machine by the LAN name: the owner's own page holds no key. */
    @Test
    fun aKeyedCallerOnThisMachineIsRefusedAndGetsNoKey() = host(Invitation.Unencrypted(LAN_NAME) { listOf(LAPTOP) }) { client ->
        val response = client.get("${InviteLinks.PATH}?k=${pairing.joinKey.value}") {
            header(TEST_PEER, LOOPBACK)
            header(HttpHeaders.Host, "$LOOPBACK:$PORT")
        }
        val body = response.bodyAsText()
        assertAll(
            { assertEquals(HttpStatusCode.Forbidden, response.status) },
            { assertEquals(1, body.split(pairing.joinKey.value).size, "no key in the answer") },
            { assertEquals("not-the-owners-page", refusedOf(body), "a keyed page on this machine is not the owner's either") },
        )
    }

    @Test
    fun aHostOnLoopbackAloneHasNoInvite() = host(Invitation.Closed) { client ->
        assertEquals(HttpStatusCode.NotFound, client.invite(LOOPBACK).status)
    }

    /** Minted invites are a hosted board's (bee#215): a LAN or loopback host neither mints nor redeems one. */
    @Test
    fun onlyAHostedBoardMintsOrRedeemsAnInvite() {
        for (invitation in listOf(Invitation.Unencrypted(LAN_NAME) { listOf(LAPTOP) }, Invitation.Closed)) {
            host(invitation) { client ->
                val mint = client.post(InviteLinks.PATH) {
                    header(TEST_PEER, LOOPBACK)
                    header(HttpHeaders.Host, "$LOOPBACK:$PORT")
                }
                val redeem = client.post(InviteWire.REDEEM_PATH) {
                    header(TEST_PEER, LAN_DEVICE)
                    header(HttpHeaders.Host, "$LAPTOP:$PORT")
                    setBody("""{"invite":"x","name":"sam"}""")
                }
                assertAll(
                    { assertEquals(HttpStatusCode.NotFound, mint.status, "mint on $invitation") },
                    { assertEquals(HttpStatusCode.NotFound, redeem.status, "redeem on $invitation") },
                )
            }
        }
    }

    @Test
    fun aHostWithNoAddressOnTheNetworkStillGivesItsNamedLink() = host(Invitation.Unencrypted(LAN_NAME) { emptyList() }) { client ->
        val links = Json.decodeFromString(InviteLinks.serializer(), client.invite(LOOPBACK).bodyAsText())
        assertAll(
            { assertEquals(emptyList(), links.numeric) },
            { assertEquals("http://$LAN_NAME:$PORT/?k=${pairing.joinKey.value}", links.primary) },
        )
    }

    @Test
    fun aLanJoinLinkIsHttpsWithItsPin() {
        val tls = identity(HostNames(listOf("localhost", LAN_NAME), listOf(ip(LAPTOP))))
        host(Invitation.Open({ listOf(LAPTOP) }, tls)) { client ->
            val links = Json.decodeFromString(InviteLinks.serializer(), client.invite(LOOPBACK).bodyAsText())
            val joined = "?k=${pairing.joinKey.value}&ca=${tls.caPin.encoded}"
            assertAll(
                { assertEquals(listOf("https://$LAPTOP:$PORT/$joined"), links.numeric) },
                { assertEquals("https://$LAN_NAME:$PORT/$joined", links.named) },
            )
        }
    }

    /** Review Focus 1: a running host serves the leaf it started with, so a link never names an address it gained since. */
    @Test
    fun aLinkOffersOnlyAddressesTheServedLeafNames() {
        val tls = identity(HostNames(listOf("localhost"), listOf(ip(LAPTOP))))
        host(Invitation.Open({ listOf(LAPTOP, OTHER_ADDRESS) }, tls)) { client ->
            val links = Json.decodeFromString(InviteLinks.serializer(), client.invite(LOOPBACK).bodyAsText())
            assertAll(
                { assertEquals(listOf(LAPTOP), links.numeric.map { it.substringAfter("https://").substringBefore(':') }) },
                { assertFalse(links.numeric.any { OTHER_ADDRESS in it }) },
            )
        }
    }

    @Test
    fun aLeafWithNoLocalNameHasNoNamedLink() {
        val tls = identity(HostNames(listOf("localhost"), listOf(ip(LAPTOP))))
        host(Invitation.Open({ listOf(LAPTOP) }, tls)) { client ->
            val links = Json.decodeFromString(InviteLinks.serializer(), client.invite(LOOPBACK).bodyAsText())
            assertAll(
                { assertNull(links.named) },
                { assertEquals(links.numeric.single(), links.primary) },
            )
        }
    }

    @Test
    fun aLeafThatNamesNothingTheHostHasGivesNoLink() {
        val tls = identity(HostNames(listOf("localhost"), listOf(ip(LAPTOP))))
        host(Invitation.Open({ listOf(OTHER_ADDRESS) }, tls)) { client ->
            val response = client.invite(LOOPBACK)
            val body = response.bodyAsText()
            assertAll(
                { assertEquals(HttpStatusCode.NotFound, response.status) },
                { assertFalse(pairing.joinKey.value in body) },
            )
        }
    }

    @Test
    fun anUnencryptedHostsLinkIsPlainAndUnpinned() = host(Invitation.Unencrypted(LAN_NAME) { listOf(LAPTOP) }) { client ->
        val links = Json.decodeFromString(InviteLinks.serializer(), client.invite(LOOPBACK).bodyAsText())
        assertAll(
            { assertEquals("http://$LAPTOP:$PORT/?k=${pairing.joinKey.value}", links.primary) },
            { assertFalse((links.numeric + listOfNotNull(links.named)).any { "ca=" in it }) },
        )
    }

    private fun identity(names: HostNames): HostTlsIdentity =
        HostCertificateAuthority.mint("bee host test", PermittedNames.LocalNetwork, 30.days, Clock.System).issue(names, LeafLifetime.Maximum, Clock.System)

    private fun ip(literal: String): InetAddress = InetAddress.ofLiteral(literal)

    @Test
    fun lanOrderKeepsIpv4OffLoopbackAndLinkLocalPrivateFirst() {
        val given = listOf("127.0.0.1", "169.254.10.2", "fe80::1", "203.0.113.9", "192.168.1.5", "::1", "10.0.0.7").map(InetAddress::ofLiteral)
        assertEquals(listOf("192.168.1.5", "10.0.0.7", "203.0.113.9"), lanOrder(given))
    }

    private companion object {
        const val TEST_PEER = "X-Bee-Test-Peer"
        const val LOOPBACK = "127.0.0.1"
        const val LAN_DEVICE = "192.168.1.20"

        /** The laptop's own LAN address, a second one it has (a VPN, say), its LAN name, and its port. */
        const val LAPTOP = "192.168.1.5"
        const val OTHER_ADDRESS = "10.8.0.2"
        const val LAN_NAME = "tractatus.local"
        const val PORT = 8233

        val TEST_PEERS = PeerAddress { call -> Caller.byPeer(requireNotNull(call.request.headers[TEST_PEER]) { "rig: no $TEST_PEER header" }) }

        fun arrivalOf(peer: String) = Arrival(if (isLoopback(peer)) LOOPBACK else LAPTOP, PORT, "http")

        val TEST_ARRIVALS = ArrivalAddress { call -> arrivalOf(TEST_PEERS.of(call).address) }
    }
}
