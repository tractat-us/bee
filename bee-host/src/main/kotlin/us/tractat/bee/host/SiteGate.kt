package us.tractat.bee.host

import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.util.AttributeKey
import java.net.InetAddress

/**
 * The host's own end of a call's connection: the address and port the dialler reached, and the
 * [scheme] it spoke there, `http` or `https` ([Listener.scheme]).
 */
data class Arrival(val address: String, val port: Int, val scheme: String)

/** Where a call arrived, at the host's end. */
fun interface ArrivalAddress {
    fun of(call: ApplicationCall): Arrival

    companion object {
        /**
         * The TCP socket's local end, and whether it spoke TLS, never a header: a header is
         * whatever the dialler says it is.
         */
        val DIRECT: ArrivalAddress = ArrivalAddress { Arrival(it.request.local.localAddress, it.request.local.localPort, it.request.local.scheme) }
    }
}

/**
 * Which calls come from the host's own site (bee#45). A call passes only when:
 *
 * - its `Host` names the port it arrived on, and a name the host goes by: `localhost`, a name in
 *   [names], or the very IP address it arrived on (`127.0.0.1`, `[::1]`, a LAN address). A DNS
 *   rebinding attack needs a name the attacker owns, and no such name is ever one of these.
 *   Or its `Host` is a [PublicUrl]'s authority in [publicUrls], on whatever port it arrived: a
 *   TLS-terminating proxy dials the host on a port of its own (bee#145).
 * - its `Origin`, if it has one, is the host's own: the public URL's origin for a public `Host`,
 *   else the scheme the call arrived over, `http://` or `https://`, and the call's `Host`. A page from any other site, or from another port on
 *   this machine, has another origin, and a browser always says so on a WebSocket. The JVM bridge
 *   sends no `Origin`, so a missing one passes.
 * - its Fetch Metadata, if it has any, says what the call's path allows (bee#54). A page loading
 *   the host as an `<img>`, a `<script>`, a frame or a no-cors `fetch` sends no `Origin`, but a
 *   browser marks it `Sec-Fetch-Site: cross-site`, or `same-site` from another port on this
 *   machine. So:
 *   - **the page**, at a path in [PAGE_PATHS], takes a top-level navigation from anywhere:
 *     `Sec-Fetch-Mode: navigate` with `Sec-Fetch-Dest: document` from another site, so a join
 *     link opened from chat still works, and `none`, a typed URL or a bookmark. A call from another
 *     site that isn't such a navigation is refused, so no site frames the page. A prefetch or a
 *     prerender (`Sec-Purpose`) is refused here too, even from the host's own site: Chrome would
 *     admit the page, then see its subresources and sockets refused, and activate it blank. On a
 *     refusal Chrome drops the speculation and navigates normally.
 *   - **every other path** (`/pair`, `/board-id`, the sockets, the page's scripts) takes only
 *     `same-origin`, which is the page's own calls. No legitimate caller navigates to one, and a
 *     browser marks a navigation it can't attribute `none`: Chromium marks another site's
 *     speculation-rules prefetch that way. A call carrying `Sec-Purpose` is refused
 *     on every path, as above.
 *
 *   A call with no `Sec-Fetch-Site` passes on any path: the bridge sends none, nor does a browser
 *   older than these headers. The page paths are an allow-list, so any other spelling of a path,
 *   such as `/%70air`, gets the stricter rule.
 *
 * A browser can reach a loopback host from any page it shows, and loopback needs no key
 * ([mountEndpoints]), so without this any site open on the laptop could read and write the board.
 *
 * @param names the names the host answers to beyond `localhost`: its LAN name under [Reach.Lan],
 *   and any `--host-name`. Compared without case, as browsers lower-case a host name.
 * @param publicUrls the URLs a proxy serves the host at: `--public-url`'s under [Reach.Public]
 */
class SiteRule(names: Set<String>, private val publicUrls: Set<PublicUrl> = emptySet()) {
    private val names: Set<String> = names.mapTo(mutableSetOf(LOCALHOST)) { it.lowercase() }

    /**
     * Why a call to [path] (as sent, before any decoding, without its query), with [headers] and
     * arriving at [arrival], isn't from the host's site; null if it is.
     */
    fun refusal(path: String, headers: Headers, arrival: Arrival): String? = (answer(path, headers, arrival) as? SiteAnswer.Refused)?.reason

    /** Whether a call to [path] with [headers], arriving at [arrival], is from the host's site, and if so at what [ownOrigin]. */
    fun answer(path: String, headers: Headers, arrival: Arrival): SiteAnswer {
        val ownOrigin = ownOrigin(headers, arrival) ?: return SiteAnswer.Refused("This host doesn't go by \"${headers[HttpHeaders.Host]}\".")
        val origin = headers[HttpHeaders.Origin]
        val refusal = when {
            origin != null && origin.lowercase() != ownOrigin -> "Only the board's own page may call this host, not one from $origin."
            headers[SEC_PURPOSE] != null -> "This host doesn't answer a prefetch or a prerender."
            path in PAGE_PATHS -> "Another site may only link to the board's page, not load it.".takeIf { fromAnotherSite(headers) && !topLevelNavigation(headers) }
            !fromOwnOriginOrUnmarked(headers) -> "Only the board's own page may call this; another site may only link to the page."
            else -> null
        }
        return refusal?.let(SiteAnswer::Refused) ?: SiteAnswer.Own(ownOrigin)
    }

    /**
     * The origin of the host's own page, for a call whose `Host` is in [headers] and that arrived at
     * [arrival]: a [PublicUrl]'s origin, or the arrival's scheme and the name the call used. Null when the host
     * doesn't go by that name there. It is only ever one of the names this rule was given, or the
     * address the call arrived at, so a relaying server can't choose it.
     */
    private fun ownOrigin(headers: Headers, arrival: Arrival): String? = headers[HttpHeaders.Host]?.let(::authority)?.let { originFor(it, arrival) }

    private fun fromAnotherSite(headers: Headers): Boolean =
        headers[FETCH_SITE].let { it.equals("cross-site", ignoreCase = true) || it.equals("same-site", ignoreCase = true) }

    private fun topLevelNavigation(headers: Headers): Boolean =
        headers[FETCH_MODE].equals("navigate", ignoreCase = true) && headers[FETCH_DEST].equals("document", ignoreCase = true)

    private fun fromOwnOriginOrUnmarked(headers: Headers): Boolean =
        headers[FETCH_SITE].let { it == null || it.equals("same-origin", ignoreCase = true) }

    /**
     * The origin of the host's own page when a call names it [named] and arrives at [arrival]: a
     * public URL's, on any port the proxy dialled, else the arrival's scheme and [named] when the
     * host goes by it there, its default port the scheme's; null when it doesn't.
     */
    private fun originFor(named: Authority, arrival: Arrival): String? =
        publicUrls.firstOrNull { named.name == it.host && named.portOr(PublicUrl.defaultPort(it.scheme)) == it.port }?.origin
            ?: "${arrival.scheme}://${named.spelled(PublicUrl.defaultPort(arrival.scheme))}".takeIf { answersTo(named, arrival) }

    private fun answersTo(named: Authority, arrival: Arrival): Boolean =
        named.portOr(PublicUrl.defaultPort(arrival.scheme)) == arrival.port && (named.name in names || sameAddress(named.name, arrival.address))

    private companion object {
        /** The page's own paths, the only ones another site may navigate to: what `staticResources("/", "web")` serves as `index.html`. */
        val PAGE_PATHS = setOf("/", "/index.html")
        const val LOCALHOST = "localhost"
        const val SEC_PURPOSE = "Sec-Purpose"
        const val FETCH_SITE = "Sec-Fetch-Site"
        const val FETCH_MODE = "Sec-Fetch-Mode"
        const val FETCH_DEST = "Sec-Fetch-Dest"
        const val MAX_PORT = 65_535
    }

    /**
     * A `Host` authority, lower-cased: an IPv6 address keeps its brackets. [port] is the one it
     * names, if any; which port none means depends on the scheme the caller dialled.
     */
    private data class Authority(val name: String, val port: Int?) {
        fun portOr(default: Int): Int = port ?: default

        /** As a browser writes it in an origin: no port when it is the scheme's [default]. */
        fun spelled(default: Int): String = if (portOr(default) == default) name else "$name:$port"
    }

    /** [raw] as `name[:port]` or `[v6][:port]`, or null if it is neither. */
    private fun authority(raw: String): Authority? {
        val text = raw.lowercase()
        val (name, port) = if (text.startsWith('[')) {
            val close = text.indexOf(']').takeIf { it > 0 } ?: return null
            text.substring(0, close + 1) to text.substring(close + 1)
        } else {
            text.substringBefore(':') to text.substring(text.substringBefore(':').length)
        }
        val number = when {
            port.isEmpty() -> null
            port.startsWith(':') -> port.drop(1).toIntOrNull()?.takeIf { it in 1..MAX_PORT } ?: return null
            else -> return null
        }
        return Authority(name, number).takeIf { name.isNotEmpty() }
    }

    /** Whether [name] is an IP literal for the same address as [arrived]. A name that isn't a literal never is. */
    private fun sameAddress(name: String, arrived: String): Boolean {
        val literal = literalOrNull(name.removePrefix("[").removeSuffix("]")) ?: return false
        return literal == literalOrNull(arrived)
    }

    private fun literalOrNull(text: String): InetAddress? = try {
        InetAddress.ofLiteral(text)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** [SiteRule.answer]: a call from the host's own site, at [Own.origin], or one [Refused] for [Refused.reason]. */
sealed interface SiteAnswer {
    /** From the host's own site, whose page's origin, for this call, is [origin]. */
    data class Own(val origin: String) : SiteAnswer

    data class Refused(val reason: String) : SiteAnswer
}

/** Where [installSiteGate] puts the host's own origin on each call it lets through ([ownOriginOf]). */
private val OWN_ORIGIN: AttributeKey<String> = AttributeKey("BeeOwnOrigin")

/**
 * The host's own origin for [call], as the site gate found it ([SiteRule.answer]): only ever a name
 * the host goes by, so a relaying server can't choose it. Throws when no site gate let [call]
 * through, so wiring that drops [installSiteGate] fails loudly instead of skipping what needs it.
 */
internal fun ownOriginOf(call: ApplicationCall): String =
    checkNotNull(call.attributes.getOrNull(OWN_ORIGIN)) { "No site gate let ${call.request.path()} through: installSiteGate must run on every call." }

/**
 * Refuses, with a 403 before any route runs, every call [rule] says isn't from the host's own site,
 * and puts the call's own origin on every call it lets through ([ownOriginOf]). Ktor still routes a
 * call refused here, so a route's own plugin must skip a call already answered.
 * Installed on the application, not on chosen routes, so a route added later, anywhere, is behind
 * it too: the board and claims sockets, `/pair`, `/board-id` and the page alike. A browser marks a
 * call from another site by its `Origin` or its Fetch Metadata, so no page on another site reaches
 * any of them except by a top-level navigation to the page itself, which only opens the board's
 * own page, or in a browser too old to send Fetch Metadata ([SiteRule]). The rule sees the path
 * as the call spelled it, so a route added later is held to the stricter, non-page rule.
 *
 * Workaround for kuilt#3146, which asks kuilt's server looms for a handshake check of their own.
 */
fun Application.installSiteGate(rule: SiteRule, arrivals: ArrivalAddress) {
    install(
        createApplicationPlugin("BeeSiteGate") {
            onCall { call ->
                when (val answer = rule.answer(call.request.path(), call.request.headers, arrivals.of(call))) {
                    is SiteAnswer.Own -> call.attributes.put(OWN_ORIGIN, answer.origin)
                    is SiteAnswer.Refused -> call.respond(HttpStatusCode.Forbidden, answer.reason)
                }
            }
        },
    )
}
