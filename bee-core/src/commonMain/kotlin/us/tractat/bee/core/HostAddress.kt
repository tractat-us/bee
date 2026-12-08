package us.tractat.bee.core

import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLQueryComponent
import io.ktor.http.encodedPath
import io.ktor.http.parseUrl
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.websocket.WebSocketAdvertisement

/**
 * Where a bee host is, for a peer that dials it from a process (the bridge, a companion): its
 * root, and the key its sockets carry if it has one. Invariant: **every socket dialled through
 * this address carries its key, and nothing prints the key.** [toString] says only that there is
 * one, and a failure from one of its sockets, which can name the URL it dialled, is logged as
 * [describe] renders it, with the key [redact]ed.
 *
 * A key is what lets a peer off the host's machine past the socket gate: the host refuses a
 * non-loopback socket without one in its `?k=`. A `--lan` host prints a join link that holds one,
 * and [parse] takes that link as it is pasted.
 *
 * Invariant 4 of `docs/architecture/transport.md`: **no address on the network exists without a
 * pin, but a page's own** ([trust]). [parse] gives a LAN address only as [HostTrust.Pinned], from
 * an `https://` join link's `ca=`; a plain one never parses. [ofPage] is the page's, whose browser
 * checks its own TLS.
 */
class HostAddress private constructor(private val root: Url, private val key: String?, val trust: HostTrust) {
    /** The host's root over HTTP or HTTPS, `http://host:port`: where [askBoardId] asks, and where the page is. */
    val http: String get() = root.toString()

    /**
     * The host as dialled, a name or an address literal with no brackets: what a TLS client checks
     * the host's certificate against, rather than a reverse lookup of the address.
     */
    val hostName: String get() = root.host.removeSurrounding("[", "]")

    /**
     * The WebSocket at [path] (`/ws/board`) on this host: `ws://` under `http://`, `wss://` under
     * `https://`, with the key in its `?k=` if this address has one.
     */
    fun socket(path: String): String = URLBuilder(root).apply {
        protocol = if (root.protocol == URLProtocol.HTTPS) URLProtocol.WSS else URLProtocol.WS
        encodedPath = path
        key?.let { parameters.append(PairingWire.KEY_PARAM, it) }
    }.buildString()

    /**
     * Where a client dials the board: the host's `/ws/board` socket, key included, as the one
     * existing rendezvous. The bridge, the companion, the page and the app all dial the board
     * through this, so the socket's path and its key change in one place.
     */
    fun boardRendezvous(): Rendezvous =
        Rendezvous.Existing(WebSocketAdvertisement(socket(BOARD_PATH), PeerId(BOARD_HOST_PEER), BOARD_SESSION))

    /** [text] with this address's key, as given or URL-encoded, replaced by `…` wherever it appears. */
    fun redact(text: String): String =
        key?.let { listOf(it.encodeURLParameter(), it.encodeURLQueryComponent(), it).distinct() }.orEmpty()
            .fold(text) { redacted, written -> redacted.replace(written, REDACTED) }

    /**
     * [failure] as a log line may show it: each throwable in its cause chain, its class and its
     * [redact]ed message. A dial's failure can name the URL it dialled, `?k=` and all (Ktor CIO's
     * connect timeout does), so a failure from this address's sockets is logged through this,
     * never as the raw throwable.
     */
    fun describe(failure: Throwable): String =
        generateSequence(failure) { it.cause.takeUnless { cause -> cause === it } }
            .take(MAX_CAUSES)
            .joinToString("; caused by ") { "${it::class.simpleName}: ${redact(it.message.orEmpty())}" }

    override fun toString(): String = if (key == null) http else "$http, with a join key"

    companion object {
        /** The board relay's WebSocket route. */
        const val BOARD_PATH: String = "/ws/board"

        /** The host's peer id on the board socket. */
        private const val BOARD_HOST_PEER = "bee-host"

        /** The session name the board socket's advertisement carries. */
        private const val BOARD_SESSION = "board"

        /** What [redact] puts where the key was. */
        private const val REDACTED = "…"

        /** How much of a cause chain [describe] shows: a cycle can't make it endless. */
        private const val MAX_CAUSES = 16

        private val SCHEMES = mapOf(
            "ws" to URLProtocol.HTTP,
            "http" to URLProtocol.HTTP,
            "wss" to URLProtocol.HTTPS,
            "https" to URLProtocol.HTTPS,
        )

        /**
         * The host [text] names: `ws://host:port`, `wss://host:port`, `http://host:port/`,
         * `https://host:port/`, or a join link, `https://host:port/?k=<key>&ca=<pin>`. A trailing
         * `/` is optional. A WebSocket scheme names the same host over HTTP: `ws` is `http`, `wss`
         * is `https`. Its [trust]:
         *
         * - a loopback host (`localhost`, `127.x`, `::1`) is [HostTrust.Loopback], over any scheme;
         * - an `https` or `wss` LAN host ([isLanHost]) is [HostTrust.Pinned], by its `ca=`, which it
         *   must carry;
         * - any other `https` or `wss` host is [HostTrust.Public], with no `ca=`.
         *
         * A plain address on the network never parses: bee joins a 🐝board on the network only by
         * its `https://` join link.
         *
         * @throws IllegalArgumentException if [text] is none of those: another scheme, no host, a
         *   path, a fragment, a query other than one non-empty `k` and a `ca` where one belongs, a
         *   malformed pin, a plain address off loopback. The message never holds the key.
         */
        fun parse(text: String): HostAddress {
            val (root, key, pin) = parsed(text, PairingWire.CA_PARAM)
            val shown = shown(text.trim())
            val trust = when {
                isLoopbackHost(root.host) -> HostTrust.Loopback
                root.protocol != URLProtocol.HTTPS -> throw IllegalArgumentException(
                    "\"$shown\" is a plain address on the network: bee joins a board on the network only by its https:// join link. Ask its owner for a fresh one.",
                )
                isLanHost(root.host) -> HostTrust.Pinned(
                    requireNotNull(pin) { "\"$shown\" carries no ${PairingWire.CA_PARAM}=: copy the board's whole https:// join link, which names the host's certificate." },
                )
                else -> HostTrust.Public.also {
                    require(pin == null) { "\"$shown\" is a public host, which carries no ${PairingWire.CA_PARAM}=: its certificate is publicly trusted." }
                }
            }
            return HostAddress(root, key, trust)
        }

        /**
         * The address of the host that served the page at [origin], with the page's [key] if it
         * has one: [HostTrust.Browser], since the browser checks the page's TLS itself, so it
         * carries no pin. For the page alone.
         *
         * @throws IllegalArgumentException if [origin] isn't a page's `http://` or `https://` root
         */
        fun ofPage(origin: String, key: String?): HostAddress {
            val (root, _, _) = parsed(origin, caParam = null)
            return HostAddress(root, key, HostTrust.Browser)
        }

        /**
         * Whether [host], a URL's host, is on the local network, where a host's own CA vouches for
         * it: a name ending `.local`, or an address literal that is private (10/8, 172.16/12,
         * 192.168/16), CGNAT (100.64/10), link-local (169.254/16, fe80::/10) or unique-local
         * (fc00::/7).
         */
        fun isLanHost(host: String): Boolean {
            val name = host.lowercase().removePrefix("[").removeSuffix("]")
            if (name.endsWith(".local")) return true
            ipv4(name)?.let { (a, b) ->
                return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127) || (a == 169 && b == 254)
            }
            val first = name.takeIf { ':' in it }?.substringBefore(':')?.ifEmpty { "0" }?.toIntOrNull(16) ?: return false
            return first and 0xFE00 == 0xFC00 || first and 0xFFC0 == 0xFE80
        }

        /** Whether [host], a URL's host, names this machine: `localhost`, `127.x` or `::1`. */
        private fun isLoopbackHost(host: String): Boolean {
            val name = host.lowercase().removePrefix("[").removeSuffix("]")
            return name == "localhost" || name == "::1" || name == "0:0:0:0:0:0:0:1" || ipv4(name)?.first == 127
        }

        /** The first two octets of a dotted-quad IPv4 literal, or null for anything else. */
        private fun ipv4(name: String): Pair<Int, Int>? {
            val octets = name.split('.').map { it.toIntOrNull() }
            if (octets.size != 4 || octets.any { it == null || it !in 0..255 }) return null
            return octets[0]!! to octets[1]!!
        }

        /** A pin as the join link writes it: 43 characters of unpadded base64url naming a 32-byte digest. */
        private val PIN = Regex("[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]")

        private data class Parsed(val root: Url, val key: String?, val pin: String?)

        /** [text]'s root, key and, where [caParam] is allowed, pin, each checked; see [parse]. */
        private fun parsed(text: String, caParam: String?): Parsed {
            val trimmed = text.trim()
            val scheme = trimmed.substringBefore("://", missingDelimiterValue = "").lowercase()
            val protocol = requireNotNull(SCHEMES[scheme]) {
                "\"${shown(trimmed)}\" isn't a bee host: give ws://, wss://, http:// or https:// and the host's name or address, or the join link the host prints."
            }
            val url = requireNotNull(parseUrl(trimmed)) { "\"${shown(trimmed)}\" isn't a URL." }
            require(url.host.isNotEmpty()) { "\"${shown(trimmed)}\" names no host." }
            require(url.encodedPath.isEmpty() || url.encodedPath == "/") {
                "\"${shown(trimmed)}\" names a path, ${url.encodedPath}: give the host's root, or its join link."
            }
            require(url.fragment.isEmpty()) { "\"${shown(trimmed)}\" has a fragment: give the host's root, or its join link." }
            val others = url.parameters.names() - setOfNotNull(PairingWire.KEY_PARAM, caParam)
            require(others.isEmpty()) {
                "\"${shown(trimmed)}\" carries ${others.sorted().joinToString()}: a join link carries only its key, ${PairingWire.KEY_PARAM}, and its host's pin, ${PairingWire.CA_PARAM}."
            }
            val pins = caParam?.let { url.parameters.getAll(it) }.orEmpty()
            require(pins.size <= 1) { "\"${shown(trimmed)}\" carries more than one ${PairingWire.CA_PARAM}." }
            require(pins.all(PIN::matches)) { "\"${shown(trimmed)}\" carries a ${PairingWire.CA_PARAM}= that isn't a pin: copy the whole join link." }
            val keys = url.parameters.getAll(PairingWire.KEY_PARAM).orEmpty()
            require(keys.size <= 1) { "\"${shown(trimmed)}\" carries more than one key." }
            require(keys.all { it.isNotBlank() }) { "\"${shown(trimmed)}\" carries an empty key: copy the whole join link." }
            // A link cut off at `?k` or `?` parses with no key at all, and would meet the gate's 403 on every dial.
            require('?' !in trimmed || keys.size == 1) { "\"${shown(trimmed)}\" ends where its key should be: copy the whole join link." }
            val root = URLBuilder(protocol = protocol, host = url.host, port = url.specifiedPort).build()
            return Parsed(root, keys.singleOrNull(), pins.singleOrNull())
        }

        /** [text] as a message may show it: without its query or fragment, so never with a key. */
        private fun shown(text: String): String = text.substringBefore('?').substringBefore('#')
    }
}

/**
 * How a peer trusts the host a [HostAddress] names (`docs/architecture/transport.md`, the client
 * table): what a dial through it checks before any key goes on the wire.
 */
sealed interface HostTrust {
    /**
     * A `--lan` host's own CA, by its [pin]: 43 characters of unpadded base64url, checked here by
     * shape. bee-core is common code and can't see kuilt's JVM `CaPin`; the bridge parses it with
     * `CaPin.parse` and dials through kuilt's pinning trust manager.
     */
    data class Pinned(val pin: String) : HostTrust

    /** This machine, over plain HTTP: a loopback socket never crosses a network. */
    data object Loopback : HostTrust

    /** A hosted 🐝board behind a publicly trusted certificate (bee#145): the platform's trust. */
    data object Public : HostTrust

    /** The page's own host, which its browser has already checked. Only [HostAddress.ofPage] gives it. */
    data object Browser : HostTrust
}
