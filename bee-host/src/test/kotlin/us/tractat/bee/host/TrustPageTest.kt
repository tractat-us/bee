package us.tractat.bee.host

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CompletableDeferred
import us.tractat.bee.core.BoardId
import us.tractat.kuilt.test.assertAll
import us.tractat.kuilt.websocket.tls.HostCertificateAuthority
import us.tractat.kuilt.websocket.tls.HostNames
import us.tractat.kuilt.websocket.tls.HostTlsIdentity
import us.tractat.kuilt.websocket.tls.LeafLifetime
import us.tractat.kuilt.websocket.tls.PermittedNames
import java.net.InetAddress
import java.security.SecureRandom
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * The trust page and its downloads on the host's real endpoints in memory ([mountEndpoints]), each
 * call arriving over TLS at the laptop's LAN address unless a test says otherwise
 * (`docs/architecture/transport.md` § The browser's trust page).
 */
class TrustPageTest {
    private val pairing = Pairing({ Clock.System.now() }, SecureSecrets(SecureRandom()), memoryKeys())
    private val tls: HostTlsIdentity = HostCertificateAuthority.mint("bee host test", PermittedNames.LocalNetwork, 30.days, Clock.System)
        .issue(HostNames(listOf("localhost", LAN_NAME), listOf(InetAddress.ofLiteral(LAPTOP))), LeafLifetime.Maximum, Clock.System)

    private fun host(invitation: Invitation, scheme: String = "https", test: suspend (HttpClient) -> Unit) = testApplication {
        application {
            val desk = PairingDesk(pairing, CompletableDeferred(), Pairing.DWELL, { Clock.System.now() }, Admitters.WHOEVER_COMES)
            mountEndpoints(BoardId.mint(), pairing, SiteRule(setOf(LAN_NAME)), PEERS, { Arrival(LAPTOP, PORT, scheme) }, desk, invitation, memoryProofs())
        }
        test(client)
    }

    private suspend fun HttpClient.visit(path: String, userAgent: String = MAC): HttpResponse = get(path) {
        header(HttpHeaders.Host, "$LAPTOP:$PORT")
        header(HttpHeaders.UserAgent, userAgent)
    }

    private val open = Invitation.Open({ listOf(LAPTOP) }, tls)

    @Test
    fun theCaDownloadIsTheHostsCa() = host(open) { client ->
        val response = client.visit(CA_PATH)
        val body = response.bodyAsBytes()
        assertAll(
            { assertEquals(HttpStatusCode.OK, response.status) },
            { assertEquals(ContentType("application", "x-x509-ca-cert"), response.contentType()?.withoutParameters()) },
            { assertContentEquals(tls.authority.certificate.encoded, body) },
        )
    }

    @Test
    fun theProfileHoldsTheCa() = host(open) { client ->
        val response = client.visit(PROFILE_PATH, IPHONE)
        val body = response.bodyAsText()
        val data = Regex("<data>(.*?)</data>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1).orEmpty()
        assertAll(
            { assertEquals(ContentType("application", "x-apple-aspen-config"), response.contentType()?.withoutParameters()) },
            { assertTrue("<string>com.apple.security.root</string>" in body, body) },
            { assertContentEquals(tls.authority.certificate.encoded, Base64.getMimeDecoder().decode(data)) },
            { assertEquals(body, profile(tls), "the same CA gives the same profile, so a second install replaces the first") },
        )
    }

    @Test
    fun anIphoneIsOfferedTheProfile() = host(open) { client ->
        assertTrue("href=\"$PROFILE_PATH\"" in client.visit(PAGE_PATH, IPHONE).bodyAsText())
    }

    @Test
    fun anAndroidPhoneIsOfferedTheCertificate() = host(open) { client ->
        val page = client.visit(PAGE_PATH, ANDROID).bodyAsText()
        assertAll(
            { assertTrue("href=\"$CA_PATH\"" in page, page) },
            { assertTrue("Install a certificate" in page, page) },
        )
    }

    @Test
    fun aMacIsOfferedTheCertificate() = host(open) { client ->
        val page = client.visit(PAGE_PATH, MAC).bodyAsText()
        assertAll(
            { assertTrue("href=\"$CA_PATH\"" in page, page) },
            { assertTrue("Always Trust" in page, page) },
            { assertTrue(pairing.joinKey.value !in page, "the page carries no key") },
        )
    }

    @Test
    fun noTrustRouteOnLoopbackUnencryptedOrHosted() {
        val unencrypted = Invitation.Unencrypted(LAN_NAME) { listOf(LAPTOP) }
        val statuses = mutableMapOf<String, HttpStatusCode>()
        for (path in listOf(CA_PATH, PROFILE_PATH, PAGE_PATH)) {
            host(open, scheme = "http") { statuses["$path on loopback"] = it.visit(path).status }
            host(unencrypted, scheme = "http") { statuses["$path unencrypted"] = it.visit(path).status }
            host(Invitation.Closed, scheme = "http") { statuses["$path, loopback alone"] = it.visit(path).status }
        }
        assertAll(*statuses.map { (where, status) -> { assertEquals(HttpStatusCode.NotFound, status, where) } }.toTypedArray())
    }

    private companion object {
        const val LAPTOP = "192.168.1.5"
        const val LAN_NAME = "tractatus.local"
        const val PORT = 8233
        const val IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
        const val ANDROID = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        const val MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"

        val PEERS = PeerAddress { Caller.byPeer("192.168.1.20") }
    }
}
