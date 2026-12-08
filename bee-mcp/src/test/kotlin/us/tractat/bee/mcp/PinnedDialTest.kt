package us.tractat.bee.mcp

import io.ktor.client.engine.cio.CIOEngineConfig
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import us.tractat.bee.core.BoardId
import us.tractat.bee.core.HostAddress
import us.tractat.bee.core.askBoardId
import us.tractat.kuilt.test.assertAll
import us.tractat.kuilt.websocket.tls.HostCertificateAuthority
import us.tractat.kuilt.websocket.tls.HostNames
import us.tractat.kuilt.websocket.tls.HostTlsIdentity
import us.tractat.kuilt.websocket.tls.LeafLifetime
import us.tractat.kuilt.websocket.tls.PermittedNames
import us.tractat.kuilt.websocket.tls.hostTlsConnector
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/**
 * The bridge's client against a TLS server on this machine's LAN address
 * (`docs/architecture/transport.md` invariant 4): it reads a host whose CA its link pins, and
 * refuses any other, never falling back. A LAN address, not loopback, since a loopback address
 * parses as [us.tractat.bee.core.HostTrust.Loopback] and is never pinned; a machine with none
 * fails, saying so, and never skips.
 */
class PinnedDialTest {
    private val servers = mutableListOf<EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>>()
    private val served = AtomicInteger()

    @AfterTest
    fun stop() {
        servers.forEach { it.stop(0, 0) }
    }

    @Test
    fun theBridgeReadsABoardWhosePinMatches() = runBlocking<Unit> {
        val identity = authority().issue(leafNames(), LeafLifetime.Maximum, Clock.System)
        val port = serve(identity)
        val read = peerHttpClient(linkTo(port, identity.caPin.encoded)).use { withTimeout(FENCE) { it.askBoardId(linkTo(port, identity.caPin.encoded)) } }
        assertEquals(BOARD, read)
    }

    /** Review Focus 2: a join link whose `ca=` is another CA's. The dial fails with the words, and nothing reaches a route. */
    @Test
    fun aWrongPinRefusesTheHost() = runBlocking<Unit> {
        val port = serve(authority().issue(leafNames(), LeafLifetime.Maximum, Clock.System))
        val link = linkTo(port, authority().pin.encoded)
        val failure = peerHttpClient(link).use { client -> assertFailsWith<Exception> { withTimeout(FENCE) { client.askBoardId(link) } } }
        assertAll(
            { assertEquals(PIN_REFUSAL, pinRefusal(link, failure), link.describe(failure)) },
            { assertEquals(PIN_REFUSAL, link.explain(failure)) },
            { assertEquals(0, served.get(), "no request reached the host") },
        )
    }

    /** A leaf signed by CA X, sent beside CA Y's certificate, while the link pins Y: the chain doesn't hold. */
    @Test
    fun aLeafFromAnotherCaIsRefused() = runBlocking<Unit> {
        val pinned = authority()
        val signer = authority().issue(leafNames(), LeafLifetime.Maximum, Clock.System)
        val forged = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry(ALIAS, signer.leafPrivateKey, PASSWORD, arrayOf(signer.leafCertificate, pinned.certificate))
        }
        val port = serve { sslConnector(forged, ALIAS, { PASSWORD }, { PASSWORD }) { host = LAN; port = 0 } }
        val link = linkTo(port, pinned.pin.encoded)
        val failure = peerHttpClient(link).use { client -> assertFailsWith<Exception> { withTimeout(FENCE) { client.askBoardId(link) } } }
        assertAll(
            { assertEquals(PIN_REFUSAL, pinRefusal(link, failure), link.describe(failure)) },
            { assertEquals(0, served.get(), "no request reached the host") },
        )
    }

    /**
     * CIO's default `serverName` is a reverse lookup of an address literal, which on some networks
     * gives a name the leaf doesn't carry (`mac.localdomain`), and the handshake fails. Whether it
     * does depends on the network this runs on, so the client's own setting is what's checked.
     */
    @Test
    fun aPinnedClientNamesTheHostItDials() {
        val names = listOf("https://$LAN:8233/?k=$KEY&ca=${authority().pin.encoded}", "https://[fd12::1]:8233/?k=$KEY&ca=${authority().pin.encoded}")
            .map { link -> peerHttpClient(HostAddress.parse(link)).use { (it.engine.config as CIOEngineConfig).https.serverName } }
        assertEquals(listOf(LAN, "fd12::1"), names)
    }

    @Test
    fun aBridgeNeverTrustsAsABrowser() {
        assertFailsWith<IllegalArgumentException> { peerHttpClient(HostAddress.ofPage("https://$LAN:8233", "k")) }
    }

    @Test
    fun aFailureOffAPinnedDialIsDescribedNotRefused() {
        val failure = IllegalStateException("Connection refused")
        val loopback = HostAddress.parse("ws://127.0.0.1:8233")
        assertAll(
            { assertEquals(null, pinRefusal(linkTo(8233, authority().pin.encoded), failure)) },
            { assertEquals(loopback.describe(failure), loopback.explain(failure)) },
        )
    }

    private fun authority(): HostCertificateAuthority = HostCertificateAuthority.mint("bee host test", PermittedNames.LocalNetwork, 30.days, Clock.System)

    private fun leafNames() = HostNames(listOf("localhost"), listOf(InetAddress.ofLiteral(LAN)))

    private fun linkTo(port: Int, pin: String) = HostAddress.parse("https://$LAN:$port/?k=$KEY&ca=$pin")

    private fun serve(identity: HostTlsIdentity): Int = serve { hostTlsConnector(identity, LAN, 0) }

    private fun serve(connect: NettyApplicationEngine.Configuration.() -> Unit): Int {
        val server = embeddedServer(Netty, configure = connect) {
            routing {
                get(BoardId.PATH) {
                    served.incrementAndGet()
                    call.respondText(BOARD.value)
                }
            }
        }.start(wait = false)
        servers += server
        return runBlocking { server.engine.resolvedConnectors().single().port }
    }

    private companion object {
        const val KEY = "s3cr3tJoinKey_0123456789"
        const val ALIAS = "forged"
        val PASSWORD = "test".toCharArray()
        val BOARD: BoardId = BoardId.mint()
        val FENCE = 10.seconds

        /** This machine's first site-local IPv4: what a `--lan` host serves TLS on. */
        val LAN: String by lazy {
            val found = NetworkInterface.networkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
            checkNotNull(found) { "This test needs a LAN address (a site-local IPv4) on this machine, and found none." }.hostAddress
        }
    }
}
