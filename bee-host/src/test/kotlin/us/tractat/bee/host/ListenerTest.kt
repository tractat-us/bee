package us.tractat.bee.host

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import us.tractat.bee.core.BoardId
import us.tractat.bee.core.HostAddress
import us.tractat.bee.core.PairingWire
import us.tractat.bee.mcp.peerHttpClient
import us.tractat.kuilt.test.assertAll
import us.tractat.kuilt.websocket.tls.HostCertificateAuthority
import us.tractat.kuilt.websocket.tls.HostNames
import us.tractat.kuilt.websocket.tls.HostTlsIdentity
import us.tractat.kuilt.websocket.tls.LeafLifetime
import us.tractat.kuilt.websocket.tls.PermittedNames
import us.tractat.kuilt.websocket.tls.caPinningTrustManager
import java.net.InetAddress
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import javax.net.ssl.SSLContext
import java.nio.file.Path
import kotlin.io.path.readBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * The host's listeners on real sockets (`docs/architecture/transport.md` invariant 3): a `--lan`
 * host serves plain HTTP on loopback and TLS on its LAN address, on one port. A test that binds a
 * LAN address takes this machine's first site-local IPv4 ([lanAddress]); one with none fails,
 * saying so, and never skips. These stand in for a kuilt test over a real LAN address
 * (tractat-us/kuilt#4229).
 */
class ListenerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dataDir: Path = Files.createTempDirectory("w4-listener-")
    private val started = mutableListOf<BeeHost>()

    @AfterTest
    fun stop() {
        started.forEach(BeeHost::close)
        scope.cancel()
        dataDir.toFile().deleteRecursively()
    }

    @Test
    fun loopbackPlainAndLanTlsShareOnePort() = runBlocking<Unit> {
        val host = start("--lan")
        val identity = HostTlsIdentity.decode(dataDir.resolve(HostTls.DIR).resolve(HostTls.FILE).readBytes())
        val plain = plainClient().use { it.get("http://127.0.0.1:${host.port}${BoardId.PATH}").bodyAsText() }
        // CIO checks the leaf names the host it dialled, but takes that host from a reverse lookup of an
        // address literal unless told: on a LAN address that is whatever the network calls the machine.
        val pinned = HttpClient(CIO) {
            engine {
                https {
                    trustManager = caPinningTrustManager(identity.caPin, Clock.System)
                    serverName = lanAddress()
                }
            }
        }.use {
            withTimeout(FENCE) { it.get("https://${lanAddress()}:${host.port}${BoardId.PATH}").bodyAsText() }
        }
        assertAll(
            { assertEquals(host.boardId.value, plain) },
            { assertEquals(host.boardId.value, pinned) },
        )
    }

    /**
     * A browser offers HTTP/2 over TLS, which carries no `Host` header, only `:authority`, so the
     * site gate would refuse every call it made. The TLS listener offers HTTP/1.1 alone, so a
     * client that asks for HTTP/2 gets HTTP/1.1, with its `Host`, and the board.
     */
    @Test
    fun aClientThatAsksForHttp2GetsHttp1AndTheBoard() = runBlocking<Unit> {
        val host = start("--lan")
        val identity = HostTlsIdentity.decode(dataDir.resolve(HostTls.DIR).resolve(HostTls.FILE).readBytes())
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(caPinningTrustManager(identity.caPin, Clock.System)), null) }
        val response = java.net.http.HttpClient.newBuilder().version(java.net.http.HttpClient.Version.HTTP_2).sslContext(tls).build().use { client ->
            val request = HttpRequest.newBuilder(URI("https://${lanAddress()}:${host.port}${BoardId.PATH}")).timeout(FENCE.toJavaDuration()).build()
            client.send(request, HttpResponse.BodyHandlers.ofString())
        }
        assertAll(
            { assertEquals(java.net.http.HttpClient.Version.HTTP_1_1, response.version()) },
            { assertEquals(200, response.statusCode()) },
            { assertEquals(host.boardId.value, response.body()) },
        )
    }

    @Test
    fun aPlainCallFromTheLanGetsNoBoard() = runBlocking<Unit> {
        val host = start("--lan")
        val answer = plainClient().use { client ->
            runCatching { withTimeout(FENCE) { client.get("http://${lanAddress()}:${host.port}${BoardId.PATH}") } }
        }
        // A TLS socket answers plain HTTP with no response at all, or, at most, an error status.
        answer.onSuccess { assertNotEquals(HttpStatusCode.OK, it.status) }
    }

    @Test
    fun anUnencryptedHostServesPlainOnTheLan() = runBlocking<Unit> {
        val host = start("--lan", "--unencrypted")
        val body = plainClient().use { withTimeout(FENCE) { it.get("http://${lanAddress()}:${host.port}${BoardId.PATH}").bodyAsText() } }
        assertEquals(host.boardId.value, body)
    }

    /** The page reads the pin over the TLS its browser trusts; loopback and a plain LAN host have none to give. */
    @Test
    fun theCaPinIsServedOnTlsAlone() = runBlocking<Unit> {
        val tls = start("--lan")
        val pin = HostTlsIdentity.decode(dataDir.resolve(HostTls.DIR).resolve(HostTls.FILE).readBytes()).caPin.encoded
        val link = HostAddress.parse("https://${lanAddress()}:${tls.port}/?k=${tls.pairing.joinKey.value}&ca=$pin")
        val served = peerHttpClient(link).use { withTimeout(FENCE) { it.get("${link.http}${PairingWire.CA_PIN_PATH}").bodyAsText() } }
        val onLoopback = plainClient().use { withTimeout(FENCE) { it.get("http://127.0.0.1:${tls.port}${PairingWire.CA_PIN_PATH}").status } }
        val plain = start("--lan", "--unencrypted", data = dataDir.resolve("unencrypted"))
        val unencrypted = plainClient().use { withTimeout(FENCE) { it.get("http://${lanAddress()}:${plain.port}${PairingWire.CA_PIN_PATH}").status } }
        assertAll(
            { assertEquals(pin, served) },
            { assertEquals(HttpStatusCode.NotFound, onLoopback) },
            { assertEquals(HttpStatusCode.NotFound, unencrypted) },
        )
    }

    @Test
    fun eachReachHasItsListeners() {
        val identity = mintIdentity(HostNames(listOf("localhost", "alice.local"), listOf(ip("127.0.0.1"), ip("::1"), ip("192.168.1.20"), ip("fd12::1"))))
        val consent = assertIs<UnencryptedConsent>(UnencryptedConsent.fromFlags(listOf("--unencrypted")))
        val public = HostConfig.fromArgs(listOf("--public-url", "https://bee.tractat.us/"), Path.of("/nonexistent")) { name -> FAKE_OWNER_KEY.takeIf { name == OwnerKey.ENV } }.reach
        val tls = listenersFor(Reach.Lan, null, identity)
        assertAll(
            { assertEquals(listOf<Listener>(Listener.Loopback), listenersFor(Reach.Loopback, null, null)) },
            { assertIs<Listener.Unencrypted>(listenersFor(Reach.Lan, consent, null).single()) },
            { assertEquals(Listener.Loopback, tls.first()) },
            { assertEquals(listOf("192.168.1.20", "fd12:0:0:0:0:0:0:1"), tls.drop(1).map { assertIs<Listener.Network>(it).bind }) },
            { assertEquals(setOf(Listener.HTTPS), tls.drop(1).map { it.scheme }.toSet()) },
            { assertIs<Listener.BehindProxy>(listenersFor(public, null, null).single()) },
            { assertFailsWith<IllegalArgumentException>("a LAN host with neither") { listenersFor(Reach.Lan, null, null) } },
            { assertFailsWith<IllegalArgumentException>("a network listener on loopback") { Listener.Network(ip("127.0.0.1"), identity) } },
        )
    }

    private suspend fun start(vararg flags: String, data: Path = dataDir): BeeHost {
        val config = HostConfig.fromArgs(listOf(*flags, "--port", "0", "--data-dir", data.toString()), Path.of("/nonexistent")) { null }
        return BeeHost.start(scope, config).also(started::add)
    }

    private fun plainClient(): HttpClient = HttpClient(CIO) { expectSuccess = false }

    private fun mintIdentity(names: HostNames): HostTlsIdentity =
        HostCertificateAuthority.mint("bee host test", PermittedNames.LocalNetwork, 30.days, Clock.System).issue(names, LeafLifetime.Maximum, Clock.System)

    private fun ip(literal: String): InetAddress = InetAddress.getByName(literal)

    private companion object {
        /** A fence for a hang, not a verdict. */
        val FENCE = 10.seconds
    }
}

/**
 * This machine's first site-local IPv4 address, the one the host's leaf names and binds TLS on.
 * A machine with none can't run a LAN test: it fails, saying so, never skips.
 */
internal fun lanAddress(): String = checkNotNull(lanAddresses().firstOrNull { InetAddress.getByName(it).isSiteLocalAddress }) {
    "This test needs a LAN address (a site-local IPv4) on this machine, and found none in ${lanAddresses()}."
}
