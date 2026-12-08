package us.tractat.bee.mcp

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.pingInterval
import us.tractat.bee.core.HostAddress
import us.tractat.bee.core.HostTrust
import us.tractat.bee.core.PEER_PING_INTERVAL
import us.tractat.kuilt.websocket.tls.CaPin
import us.tractat.kuilt.websocket.tls.caPinningTrustManager
import java.security.cert.CertificateException
import kotlin.time.Clock
import kotlin.time.Duration

/**
 * The HTTP client a bridge or a companion dials [host] with, for its board and claims sockets.
 * Each of its WebSockets pings every [pingInterval], so a link to a host that is gone, with no
 * FIN or RST to say so, closes and is redialled. The caller owns it and closes it.
 *
 * How it trusts the host follows [HostAddress.trust] (`docs/architecture/transport.md` invariant
 * 4): a [HostTrust.Pinned] host's TLS passes only through kuilt's [caPinningTrustManager] for the
 * link's `ca=`, never the platform's store and never plain; a [HostTrust.Public] one through the
 * platform's store; a [HostTrust.Loopback] one is plain. A bridge never dials a page's own address,
 * so [HostTrust.Browser] is refused.
 *
 * Ktor CIO checks the leaf against its `serverName`, which defaults to a reverse lookup of an
 * address literal (`mac.localdomain` for a LAN address), not a name the leaf carries; so the client
 * names the host it dials ([HostAddress.hostName]).
 *
 * @throws IllegalArgumentException for a [HostTrust.Browser] address, or a pin kuilt can't parse
 */
fun peerHttpClient(host: HostAddress, pingInterval: Duration = PEER_PING_INTERVAL, clock: Clock = Clock.System): HttpClient {
    val pinned = when (val trust = host.trust) {
        is HostTrust.Pinned -> caPinningTrustManager(CaPin.parse(trust.pin), clock)
        HostTrust.Public, HostTrust.Loopback -> null
        HostTrust.Browser -> throw IllegalArgumentException("A bridge dials a host by its join link, never by a page's own address.")
    }
    return HttpClient(CIO) {
        engine {
            https {
                serverName = host.hostName
                pinned?.let { trustManager = it }
            }
        }
        install(WebSockets) { this.pingInterval = pingInterval }
    }
}

/** What a bridge says when a pinned host's certificate isn't from the CA its join link's `ca=` names. */
const val PIN_REFUSAL: String = "The host's certificate isn't from the CA this link's ca= names: ask the board's owner for a fresh join link."

/**
 * [PIN_REFUSAL] when [failure] is a pinned dial whose certificate check refused the host: a
 * [CertificateException] among its causes, which only the trust manager throws. Null otherwise.
 */
internal fun pinRefusal(host: HostAddress, failure: Throwable): String? =
    PIN_REFUSAL.takeIf { host.trust is HostTrust.Pinned && causes(failure).any { it is CertificateException } }

/**
 * [failure] from a dial to this host as a log line may show it: [PIN_REFUSAL] when the host's
 * certificate failed its pin, else [HostAddress.describe]'s redacted cause chain.
 */
fun HostAddress.explain(failure: Throwable): String = pinRefusal(this, failure) ?: describe(failure)

private fun causes(failure: Throwable): Sequence<Throwable> =
    generateSequence(failure) { it.cause.takeUnless { cause -> cause === it } }.take(MAX_CAUSES)

private const val MAX_CAUSES = 8
