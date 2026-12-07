package us.tractat.bee.host

import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.connector
import us.tractat.kuilt.websocket.tls.HostTlsIdentity
import us.tractat.kuilt.websocket.tls.hostTlsConnector
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

/**
 * One socket the host listens on, and the scheme it speaks there (`docs/architecture/transport.md`
 * invariant 3). Plain HTTP on a network address comes only from [Unencrypted], which only
 * `--unencrypted`'s parse can make, or [BehindProxy], a hosted board's socket behind its TLS
 * proxy: [connect] builds a connector from nothing else, so no other plain listener off loopback
 * exists.
 */
sealed interface Listener {
    /** The address the socket binds. */
    val bind: String

    /** `http` or `https`: what a call arriving here was sent over. */
    val scheme: String

    /** Adds this listener's connector, on [port], to a server's [configuration]. */
    fun connect(configuration: ApplicationEngine.Configuration, port: Int)

    /** Plain HTTP on `127.0.0.1`: the owner's page and Claude, a secure context already. */
    data object Loopback : Listener {
        override val bind: String = "127.0.0.1"
        override val scheme: String = HTTP

        override fun connect(configuration: ApplicationEngine.Configuration, port: Int) = configuration.plain(bind, port)
    }

    /** TLS on one of the LAN addresses [identity]'s leaf names. Never a loopback address. */
    class Network(val address: InetAddress, val identity: HostTlsIdentity) : Listener {
        init {
            require(!address.isLoopbackAddress) { "a network listener binds a network address, not ${address.hostAddress}" }
        }

        override val bind: String = InetAddress.getByAddress(address.address).hostAddress
        override val scheme: String = HTTPS

        override fun connect(configuration: ApplicationEngine.Configuration, port: Int) = configuration.hostTlsConnector(identity, bind, port)

        override fun toString(): String = "Network($bind)"
    }

    /** `--unencrypted`: plain HTTP on every interface. Discouraged, and labelled so on the page. */
    class Unencrypted(val consent: UnencryptedConsent) : Listener {
        override val bind: String = ALL_INTERFACES
        override val scheme: String = HTTP

        override fun connect(configuration: ApplicationEngine.Configuration, port: Int) = configuration.plain(bind, port)
    }

    /** A hosted board's plain socket, which only its TLS-terminating proxy dials ([Reach.Public]). */
    class BehindProxy(val url: PublicUrl) : Listener {
        override val bind: String = ALL_INTERFACES
        override val scheme: String = HTTP

        override fun connect(configuration: ApplicationEngine.Configuration, port: Int) = configuration.plain(bind, port)
    }

    companion object {
        const val HTTP: String = "http"
        const val HTTPS: String = "https"
        private const val ALL_INTERFACES = "0.0.0.0"
    }
}

private fun ApplicationEngine.Configuration.plain(host: String, port: Int) {
    connector {
        this.host = host
        this.port = port
    }
}

/**
 * The listeners a host with [reach] opens: [Listener.Loopback] alone on loopback; on the LAN,
 * [Listener.Unencrypted] under [unencrypted], else loopback plus a [Listener.Network] for each
 * network address [identity]'s leaf names; [Listener.BehindProxy] for a hosted board.
 *
 * @throws IllegalArgumentException for a LAN host with neither consent nor identity, or both
 */
fun listenersFor(reach: Reach, unencrypted: UnencryptedConsent?, identity: HostTlsIdentity?): List<Listener> = when (reach) {
    Reach.Loopback -> listOf(Listener.Loopback)
    is Reach.Public -> listOf(Listener.BehindProxy(reach.url))
    Reach.Lan -> {
        require((unencrypted == null) != (identity == null)) { "a LAN host is either TLS, with an identity, or --unencrypted, never both or neither" }
        if (unencrypted != null) {
            listOf(Listener.Unencrypted(unencrypted))
        } else {
            listOf(Listener.Loopback) + requireNotNull(identity).names.ipAddresses.filterNot { it.isLoopbackAddress }.map { Listener.Network(it, identity) }
        }
    }
}

/**
 * The port every listener shares: [requested], or for `0` one free on every interface, found
 * first so the owner's URL and the join link name one port. Another process could take it between
 * this and the bind; the server's start then fails, as it would for any taken port.
 */
internal fun sharedPort(requested: Int, listeners: List<Listener>): Int =
    if (requested != 0 || listeners.size == 1) requested else ServerSocket().use { it.bind(InetSocketAddress(0)); it.localPort }
