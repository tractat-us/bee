package us.tractat.bee.core

import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.test.assertAll
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HostAddressTest {
    @Test
    fun aWebSocketRootIsAskedOverHttpAndDialledAsGiven() {
        val host = HostAddress.parse("ws://127.0.0.1:8233")
        assertAll(
            { assertEquals("http://127.0.0.1:8233", host.http) },
            { assertEquals("ws://127.0.0.1:8233/ws/board", host.socket("/ws/board")) },
            { assertEquals("http://127.0.0.1:8233", host.toString()) },
        )
    }

    @Test
    fun theBoardIsDialledAtItsSocketAsTheHostsExistingPeer() {
        fun board(url: String) = Rendezvous.Existing(WebSocketAdvertisement(url, PeerId("bee-host"), "board"))
        assertAll(
            { assertEquals(board("ws://127.0.0.1:8233/ws/board"), HostAddress.parse("ws://127.0.0.1:8233").boardRendezvous(), "local") },
            { assertEquals(board("wss://tractatus.local:8233/ws/board?k=$KEY"), HostAddress.parse(LINK).boardRendezvous(), "lan, key") },
            { assertEquals(board("wss://bee.example/ws/board?k=$KEY"), HostAddress.parse("https://bee.example/?k=$KEY").boardRendezvous(), "hosted, key") },
        )
    }

    @Test
    fun everyKeylessSpellingOfOneHostIsTheSameAddress() {
        val spellings = listOf("ws://127.0.0.1:8233", "ws://127.0.0.1:8233/", "http://127.0.0.1:8233", "http://127.0.0.1:8233/", "  http://127.0.0.1:8233/\n", "HTTP://127.0.0.1:8233/")
        val parsed = spellings.map(HostAddress::parse)
        assertAll(
            { assertEquals(setOf("http://127.0.0.1:8233"), parsed.map { it.http }.toSet(), "http") },
            { assertEquals(setOf("ws://127.0.0.1:8233/ws/claims"), parsed.map { it.socket("/ws/claims") }.toSet(), "socket") },
        )
    }

    @Test
    fun aSecureSchemeStaysSecure() {
        val bySocket = HostAddress.parse("wss://bee.example:8443")
        val byPage = HostAddress.parse("https://bee.example/")
        assertAll(
            { assertEquals("https://bee.example:8443", bySocket.http) },
            { assertEquals("wss://bee.example:8443/ws/board", bySocket.socket("/ws/board")) },
            { assertEquals("https://bee.example", byPage.http) },
            { assertEquals("wss://bee.example/ws/board", byPage.socket("/ws/board")) },
        )
    }

    /** The link a `--lan` host prints, pasted as is: both sockets carry its key, and the board's id is asked without it. */
    @Test
    fun theJoinLinkCarriesItsKeyOnEverySocket() {
        val host = HostAddress.parse(LINK)
        assertAll(
            { assertEquals("https://tractatus.local:8233", host.http) },
            { assertEquals("wss://tractatus.local:8233/ws/board?k=$KEY", host.socket("/ws/board")) },
            { assertEquals("wss://tractatus.local:8233/ws/claims?k=$KEY", host.socket("/ws/claims")) },
        )
    }

    @Test
    fun aKeyThatNeedsEncodingIsEncodedOnce() {
        val host = HostAddress.parse("http://127.0.0.1:8233/?k=a%2Bb")
        assertEquals("ws://127.0.0.1:8233/ws/board?k=a%2Bb", host.socket("/ws/board"))
    }

    @Test
    fun anAddressNeverPrintsItsKey() {
        val host = HostAddress.parse(LINK)
        assertAll(
            { assertEquals("https://tractatus.local:8233, with a join key", host.toString()) },
            { assertFalse(KEY in host.toString()) },
        )
    }

    @Test
    fun whatIsNoHostIsRefused() {
        val refused = listOf(
            "127.0.0.1:8233",
            "ftp://127.0.0.1:8233",
            "h",
            "http://",
            "http://127.0.0.1:8233/board",
            "http://127.0.0.1:8233/#k=$KEY",
            "http://127.0.0.1:8233/?x=1",
            "http://127.0.0.1:8233/?k=",
            "http://127.0.0.1:8233/?k",
            "http://127.0.0.1:8233/?",
            "http://127.0.0.1:8233?",
            "http://127.0.0.1:8233/?k=a&k=b",
            "",
        )
        val failures = refused.map { text -> text to assertFailsWith<IllegalArgumentException>(text) { HostAddress.parse(text) } }
        assertAll(*failures.map { (text, failure) -> { assertTrue(failure.message.orEmpty().isNotBlank(), "a reason for \"$text\"") } }.toTypedArray())
    }

    @Test
    fun aRefusalNeverShowsTheKey() {
        val failures = listOf("http://127.0.0.1:8233/board?k=$KEY", "ftp://127.0.0.1:8233/?k=$KEY", "http://127.0.0.1:8233/?k=$KEY&x=1", "http://127.0.0.1:8233/?k=$KEY&k=$KEY")
            .map { assertFailsWith<IllegalArgumentException> { HostAddress.parse(it) } }
        assertAll(*failures.map { failure -> { assertFalse(KEY in failure.message.orEmpty(), failure.message) } }.toTypedArray())
    }

    /** A connect timeout's message names the URL it dialled, key and all: what a log line shows of it holds no key. */
    @Test
    fun aDialFailureIsDescribedWithoutTheKey() {
        val host = HostAddress.parse(LINK)
        val dialled = host.socket("/ws/claims")
        val failure = IllegalStateException(
            "The claims link failed",
            RuntimeException("Connect timeout has expired [url=$dialled, connect_timeout=unknown ms]"),
        )
        val described = host.describe(failure)
        assertAll(
            { assertFalse(KEY in described, described) },
            { assertTrue("The claims link failed" in described, described) },
            { assertTrue("Connect timeout has expired [url=wss://tractatus.local:8233/ws/claims?k=…" in described, described) },
        )
    }

    @Test
    fun anEncodedKeyIsRedactedAsWrittenAndAsDecoded() {
        val host = HostAddress.parse("http://127.0.0.1:8233/?k=a%2Bb")
        assertAll(
            { assertEquals("ws://127.0.0.1:8233/ws/board?k=…", host.redact(host.socket("/ws/board"))) },
            { assertEquals("key …", host.redact("key a+b")) },
        )
    }

    @Test
    fun aKeylessAddressRedactsNothing() {
        val host = HostAddress.parse("http://127.0.0.1:8233")
        assertEquals("url=ws://127.0.0.1:8233/ws/board", host.redact("url=${host.socket("/ws/board")}"))
    }

    /** Review Focus 2: an `https://` LAN link whose `ca=` is missing never falls back to an unpinned dial. */
    @Test
    fun aNetworkHttpsAddressWithNoPinDoesNotParse() {
        val refused = assertFailsWith<IllegalArgumentException> { HostAddress.parse("https://192.168.1.20:8233/?k=abc") }
        assertTrue("ca=" in refused.message.orEmpty(), refused.message)
    }

    @Test
    fun aLocalNameWithNoPinDoesNotParse() {
        assertFailsWith<IllegalArgumentException> { HostAddress.parse("https://alice.local:8233/?k=abc") }
    }

    /** Review Focus 5: an old plain link, from a bookmark or a `~/.bee/mcp.json` written before TLS. */
    @Test
    fun aPlainNetworkAddressDoesNotParse() {
        val refusals = listOf("http://192.168.1.20:8233/?k=abc", "ws://alice.local:8233", "http://bee.example/", "http://100.64.0.7:8233/?k=abc&ca=$PIN")
            .map { text -> text to assertFailsWith<IllegalArgumentException>(text) { HostAddress.parse(text) } }
        assertAll(*refusals.map { (text, refused) -> { assertTrue("https://" in refused.message.orEmpty(), "$text: ${refused.message}") } }.toTypedArray())
    }

    @Test
    fun aLoopbackAddressNeedsNoPin() {
        assertAll(
            *listOf("http://127.0.0.1:8233/?k=abc", "ws://localhost:8233", "http://[::1]:8233", "http://127.1.2.3:8233")
                .map { text -> { assertEquals(HostTrust.Loopback, HostAddress.parse(text).trust, text) } }.toTypedArray(),
        )
    }

    @Test
    fun aPinnedLinkParsesToPinned() {
        assertAll(
            { assertEquals(HostTrust.Pinned(PIN), HostAddress.parse(LINK).trust) },
            { assertEquals(HostTrust.Pinned(PIN), HostAddress.parse("https://192.168.1.20:8233/?k=$KEY&ca=$PIN").trust) },
            { assertEquals(HostTrust.Pinned(PIN), HostAddress.parse("wss://[fd12::1]:8233/?ca=$PIN").trust, "unique-local IPv6, keyless") },
            { assertEquals(HostTrust.Pinned(PIN), HostAddress.parse("https://100.64.0.7:8233/?k=$KEY&ca=$PIN").trust, "a tailnet's CGNAT address") },
        )
    }

    @Test
    fun aMalformedPinDoesNotParse() {
        val malformed = listOf("short", "${PIN}A", PIN.dropLast(1) + "B", PIN.replace('_', '/'))
        val failures = malformed.map { pin -> pin to assertFailsWith<IllegalArgumentException>(pin) { HostAddress.parse("https://192.168.1.20:8233/?k=$KEY&ca=$pin") } }
        assertAll(
            *failures.map { (pin, failure) -> { assertFalse(KEY in failure.message.orEmpty(), "$pin: ${failure.message}") } }.toTypedArray(),
            { assertFailsWith<IllegalArgumentException>("two pins") { HostAddress.parse("$LINK&ca=$PIN") } },
        )
    }

    @Test
    fun aPublicUrlIsPublic() {
        assertAll(
            { assertEquals(HostTrust.Public, HostAddress.parse("https://bee.tractat.us/").trust) },
            { assertFailsWith<IllegalArgumentException>("a public host takes no pin") { HostAddress.parse("https://bee.tractat.us/?ca=$PIN") } },
        )
    }

    @Test
    fun aPinnedAddressDialsWithItsKeyAlone() {
        val host = HostAddress.parse(LINK)
        assertAll(
            { assertEquals("wss://tractatus.local:8233/ws/board?k=$KEY", host.socket("/ws/board")) },
            { assertFalse(PIN in host.socket("/ws/claims")) },
            { assertFalse(PIN in host.http) },
        )
    }

    @Test
    fun aPageAddressTrustsItsBrowser() {
        val page = HostAddress.ofPage("http://192.168.1.20:8233", "k")
        assertAll(
            { assertEquals(HostTrust.Browser, page.trust) },
            { assertEquals("ws://192.168.1.20:8233/ws/board?k=k", page.socket("/ws/board")) },
            { assertEquals(HostTrust.Browser, HostAddress.ofPage("https://alice.local:8233", null).trust) },
        )
    }

    private companion object {
        const val KEY = "s3cr3tJoinKey_0123456789"

        /** A host CA's pin as a join link carries it: base64url SHA-256, unpadded. */
        const val PIN = "wXj99HtPuQVrT_jSM2wxwfSmlb1p2AuVDpjgJOBM20s"

        /** A `--lan` host's join link, pasted as is. */
        const val LINK = "https://tractatus.local:8233/?k=$KEY&ca=$PIN"
    }
}
