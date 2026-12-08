package us.tractat.bee.host

import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.application.isHandled
import io.ktor.server.http.content.staticResources
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import us.tractat.bee.core.BoardId
import us.tractat.bee.core.MAX_FRAME_BYTES
import us.tractat.bee.core.PairingWire
import us.tractat.kuilt.core.Pattern
import us.tractat.bee.mcp.Admitted
import us.tractat.kuilt.identity.DeviceProofVerdict
import us.tractat.kuilt.identity.GrantVerdict
import us.tractat.kuilt.identity.PersonaVerdict
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.session.admit.HostAdmission
import us.tractat.kuilt.websocket.KtorConnectionSource
import us.tractat.kuilt.websocket.KtorDeviceProof
import us.tractat.kuilt.websocket.KtorRoomHost
import us.tractat.kuilt.websocket.KtorServerLoom
import us.tractat.kuilt.websocket.refusalStatus
import java.net.InetAddress
import java.security.SecureRandom
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.DurationUnit

/**
 * Who made a call: the [address] it came from, and whether it is [local], this machine's own,
 * which reaches the board with no key ([mountEndpoints]). Only [byPeer] and [forwarded] make one,
 * so a caller is local only when the TCP peer itself is a loopback address and no proxy stood
 * between: a forwarded address is whatever the proxy, or a dialler posing as one, says.
 */
@ConsistentCopyVisibility
data class Caller private constructor(val address: String, val local: Boolean) {
    override fun toString(): String = if (local) "Caller($address, local)" else "Caller($address)"

    companion object {
        /** A caller known by its TCP peer's [address]: local when that is a loopback address ([isLoopback]). */
        fun byPeer(address: String): Caller = Caller(address, isLoopback(address))

        /** A caller a proxy names: never local, whatever [address] says. */
        fun forwarded(address: String): Caller = Caller(address, local = false)
    }
}

/** Who each call came from ([Caller]). */
fun interface PeerAddress {
    fun of(call: ApplicationCall): Caller

    companion object {
        /**
         * The TCP peer, never a forwarded header: no proxy stands in front of the host, and a
         * header is whatever the dialler says it is.
         */
        val DIRECT: PeerAddress = PeerAddress { Caller.byPeer(it.request.local.remoteAddress) }
    }
}

/**
 * Behind one trusted proxy ([Reach.Public]): each call's caller is the client the proxy names, read
 * the way that proxy writes it ([AppendedForwardedFor] or [ClientHeader]). A call where the proxy
 * names no usable client is its TCP peer's.
 *
 * **No call is ever [Caller.local] here**, whatever its TCP peer or its headers: the proxy dials
 * from wherever it runs, a header claiming loopback came from someone who isn't, and on a hosted
 * machine loopback is the host's own processes, which hold keys like anyone. That decision is
 * [of]'s alone; a variant only reads the client's address.
 */
sealed class ForwardedPeer : PeerAddress {
    /** The client the proxy names in [headers], or null when it names none usable. */
    protected abstract fun client(headers: Headers): String?

    final override fun of(call: ApplicationCall): Caller = Caller.forwarded(client(call.request.headers) ?: call.request.local.remoteAddress)

    /**
     * A proxy that appends the client it saw to `X-Forwarded-For`: the rightmost entry, since every
     * entry left of it is whatever the client sent. Not Fly's proxy, whose rightmost entry is the
     * app's own address, the same for every client ([ClientHeader]).
     */
    data object AppendedForwardedFor : ForwardedPeer() {
        override fun client(headers: Headers): String? =
            headers.getAll(FORWARDED_FOR).orEmpty().flatMap { it.split(',') }.map(String::trim).lastOrNull { it.isNotEmpty() }
    }

    /**
     * `--client-ip-header <name>`: a proxy that sets the header [name] to the client's address
     * alone, as Fly's sets `Fly-Client-IP`. Its value names the client when it is one IP literal,
     * trimmed; anything else names none.
     */
    data class ClientHeader(val name: String) : ForwardedPeer() {
        init {
            require(FIELD_NAME.matches(name)) { "Not a header name: $name" }
        }

        override fun client(headers: Headers): String? = headers.getAll(name)?.singleOrNull()?.trim()?.takeIf(::isIpLiteral)
    }

    private companion object {
        const val FORWARDED_FOR = "X-Forwarded-For"

        /** An HTTP field name: RFC 9110's `token`. */
        val FIELD_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
    }
}

/** Whether [literal] is an IP address, written as one. A host name is not, and nor is anything unparseable. */
fun isIpLiteral(literal: String): Boolean = try {
    InetAddress.ofLiteral(literal)
    true
} catch (_: IllegalArgumentException) {
    false
}

/**
 * Whether [literal] is a loopback IP address. A host name is never loopback here, and nor is
 * anything unparseable: resolving a name would cost a lookup, and a name can say anything.
 */
fun isLoopback(literal: String): Boolean = try {
    InetAddress.ofLiteral(literal).isLoopbackAddress
} catch (_: IllegalArgumentException) {
    false
}

/** The host's two gated sockets, mounted by [mountEndpoints]. */
class HostEndpoints(val board: KtorConnectionSource, val claims: KtorRoomHost)

/**
 * Who the claims room lets in: every socket that reaches it, on [BeePolicy]'s terms. The [SocketGate]
 * has already decided, before the upgrade, so kuilt's room admits each newcomer's key with no say of
 * its own. A newcomer's pass names its own connection's room, so it brings nobody back over another
 * connection. The room checks a pass shown to it against [revocations], the host's own
 * ([HostIdentity.revocations]), and reads what it knows of a joiner's persona from [personas]
 * ([HostIdentity.personas]).
 */
internal fun claimsAdmission(revocations: RevocationList, personas: PersonaCache): HostAdmission = HostAdmission(BeePolicy(), revocations, personas)

/**
 * Mounts every route the host serves (spec §5.4, §5.7):
 *
 * - the board relay at [BoardRelay.PATH] and the claims voter at [BeeHost.CLAIMS_PATH], **behind
 *   the socket gate**. A socket must name [board] in its `?board=` ([BoardId], bee#46), and come in
 *   one of the four ways on ([admission]). Anything else is refused before the WebSocket upgrade (a
 *   403, or kuilt's status for a device proof that failed: [answerTo]), so
 *   it never reaches the hub or the voter, and a replica of another board never pushes its state.
 * - MCP over Streamable HTTP at [BeeHost.MCP_PATH] (served by [us.tractat.bee.mcp.HttpBridges]),
 *   behind the key half of the same gate. It names no board, since the bridge the host runs for it
 *   dials the board itself.
 * - the board's id at [BoardId.PATH], the pairing channel at [PairingWire.PATH] and its poll at
 *   [PairingWire.POLL_PATH], a device proof's nonce at [KtorDeviceProof.NONCE_PATH], and the page at
 *   `/`, open to all: they are what a keyless device needs, and none carries board state, presence
 *   or claims. The page's files, and only they, carry [BeeHost.PAGE_CSP].
 * - the join link at [us.tractat.bee.core.InviteLinks.PATH], to a local caller alone, and only
 *   when [invitation] is open ([inviteEndpoint]).
 *
 * The gate is installed on the route nodes kuilt's own `webSocket(path)` created, so it applies to
 * whatever request Ktor routes there, however its path was spelled. Its key half is on whatever
 * [Reach] the host binds; on [Reach.Loopback] no call can fail it.
 *
 * Before any of that, **every** call passes [site], on every route, keyed or not ([installSiteGate],
 * bee#45): loopback needs no key, so the key gate alone would let any site open in a browser on
 * the laptop reach the board.
 *
 * @param board the board this host keeps: the only one a socket may name
 * @param peers who each call came from; production passes its [Reach.peers]
 * @param arrivals where each call arrived; production passes [ArrivalAddress.DIRECT]
 * @param desk serves the pairing channel, over [pairing]
 * @param invitation whether the host has a join link to give its owner's page
 * @param proofs the host's own key, which signs the passes the claims room hands out and is the one
 *   issuer the gate trusts, its revocations, and the nonces a device proves its key over
 */
@Suppress("LongParameterList")
fun Application.mountEndpoints(
    board: BoardId,
    pairing: Pairing,
    site: SiteRule,
    peers: PeerAddress,
    arrivals: ArrivalAddress,
    desk: PairingDesk,
    invitation: Invitation,
    proofs: DeviceProofs,
): HostEndpoints {
    installSiteGate(site, arrivals)
    installBoundedWebSockets()
    val relay = KtorConnectionSource(this, BoardRelay.PATH)
    val identity = proofs.identity
    // The host has no personas: each claims room speaks as the host's own device key, as before kuilt#4054 (bee#302).
    val claims = KtorRoomHost(this, BeeHost.CLAIMS_PATH, BeeHost.CLAIMS_SERVER, Pattern(BeeHost.CLAIMS_SESSION), identity.keys, { ActAs.Device }, claimsAdmission(identity.revocations, identity.personas))
    val admit: suspend (ApplicationCall) -> GateAnswer = { call -> admission(call, peers.of(call), pairing, proofs) }
    val onBoard: suspend (ApplicationCall) -> GateAnswer = { call ->
        if (call.request.queryParameters[BoardId.PARAM] != board.value) GateAnswer.Refuse("This socket names another board, or none: reload the page.") else admit(call)
    }
    routing {
        for (gated in listOf(BoardRelay.PATH, BeeHost.CLAIMS_PATH)) {
            route(gated) { install(SocketGate) { this.answer = onBoard } }
        }
        // MCP over HTTP names no board: the host's own bridge for it does, on its loopback sockets.
        route(BeeHost.MCP_PATH) { install(SocketGate) { this.answer = admit } }
        proofs.serveNonces(this)
        // A page asks before it reads its copy, so this must never come from a cache.
        get(BoardId.PATH) {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondText(board.value)
        }
        pairingEndpoint(PairingPolls(desk, this@mountEndpoints, SecureRandom()), peers)
        inviteEndpoint(invitation, pairing, peers, arrivals)
        trustPage(invitation, arrivals)
        staticResources("/", "web") { modify { _, call -> call.response.header(BeeHost.CSP_HEADER, BeeHost.PAGE_CSP) } }
    }
    return HostEndpoints(relay, claims)
}

/**
 * Installs Ktor's [WebSockets] with a [MAX_FRAME_BYTES] bound, before kuilt's endpoints would
 * install it unbounded. kuilt skips its own install when the plugin is already there, so this sets
 * kuilt's ping too: [KtorServerLoom.DEFAULT_PING_PERIOD] as both period and pong timeout, exactly
 * what kuilt installs, or a half-open link would never be torn down. Workaround for kuilt#3145,
 * which asks kuilt's install to take a frame bound.
 */
private fun Application.installBoundedWebSockets() {
    install(WebSockets) {
        pingPeriod = KtorServerLoom.DEFAULT_PING_PERIOD
        timeout = KtorServerLoom.DEFAULT_PING_PERIOD
        maxFrameSize = MAX_FRAME_BYTES
    }
}

/**
 * The gate's answer to a call: [Let] it through as [Let.admitted], [Refuse] it for [Refuse.reason],
 * or tell it to [BackOff].
 */
internal sealed interface GateAnswer {
    class Let(val admitted: Admitted) : GateAnswer

    /** No: a [status] saying [reason]; a 403 but for a device proof that failed ([refusedProof]). */
    class Refuse(val reason: String, val status: HttpStatusCode = HttpStatusCode.Forbidden) : GateAnswer

    /** Not now: a 503 saying [reason], and to dial again after [retryAfter]. The host was too busy to check the call. */
    class BackOff(val reason: String, val retryAfter: Duration) : GateAnswer
}

/**
 * How [call] may come on, if at all (`docs/architecture/access.md` § The gate, bee#284): the first
 * of the four ways on it shows.
 *
 * 1. [Admitted.Keyed]: it proved a key over a nonce of this host's, made out to its [origin], and
 *    showed a pass on that key that the host signed and hasn't revoked. A proof that fails, or a
 *    good one with no good pass, isn't refused here: a newcomer may still come on another way.
 * 2. [Admitted.JoinLink] or [Admitted.Token]: it holds a key the host admits in its `?k=`. A key
 *    decides before loopback does, so the join link's key on this machine is still the join link's,
 *    and its session never resumes (`HttpBridges.resumable`).
 * 3. [Admitted.Local]: it came from [Caller.local], which is never so on a hosted board.
 *
 * **This file is the only place an [Admitted] is built** (`AdmittedBuildersTest`).
 *
 * A proof is checked as made out to the call's own origin, which the site gate found
 * ([ownOriginOf]); a call that gate didn't let through throws here rather than skip the proof.
 */
private suspend fun admission(call: ApplicationCall, caller: Caller, pairing: Pairing, proofs: DeviceProofs): GateAnswer {
    val origin = ownOriginOf(call)
    val byProof = proofs.verdict(call, origin)?.let { proof ->
        val persona = (proof as? DeviceProofVerdict.Proven)?.let { proofs.judge(it, origin) }
        if (persona == null) answerTo(proof, proofs.backOff) else answerTo(persona)
    }
    if (byProof is GateAnswer.Let) return byProof
    return when (pairing.bearerOf(call.request.queryParameters[PairingWire.KEY_PARAM])) {
        Bearer.JoinLink -> GateAnswer.Let(Admitted.JoinLink())
        Bearer.Token -> GateAnswer.Let(Admitted.Token())
        null -> if (caller.local) GateAnswer.Let(Admitted.Local()) else byProof ?: GateAnswer.Refuse(NO_KEY)
    }
}

private const val NO_KEY = "This device needs a key: open the page to pair it."

/**
 * What a device's [proof] comes to on its own: [Admitted.Keyed] for a proven key with a `Valid`
 * pass, or else what the call is told if it comes on no other way, which says why, by kuilt's own
 * reason (bee#305). It names the reason's kind and nothing the device didn't send: no key id.
 *
 * A proof that fails takes kuilt's status for it, `refusalStatus` ([refusedProof]): 400 for one
 * that can't be read, 401 for the rest. [DeviceProofVerdict.Overloaded], the host's spent nonces
 * full, means back off, not no: kuilt's 503, with a `Retry-After` of [backOff]. A proven key whose
 * pass isn't good has no status of kuilt's, so it is refused 403, as a call with no key is.
 *
 * Both `when`s are exhaustive, so a verdict kuilt adds fails to compile here until it has words.
 */
private fun answerTo(proof: DeviceProofVerdict, backOff: Duration): GateAnswer = when (proof) {
    is DeviceProofVerdict.Proven -> answerTo(proof.pass) { Admitted.Keyed(proof.key, persona = null) }
    DeviceProofVerdict.Malformed -> refusedProof(proof, "This device's proof or pass can't be read: reload the page.")
    DeviceProofVerdict.WrongAudience -> refusedProof(proof, "This device's proof was made out to another address or path, not this one.")
    DeviceProofVerdict.UnknownNonce -> refusedProof(proof, "This device's proof is over a nonce this host didn't issue, or issued before it restarted: fetch a fresh nonce and dial again.")
    DeviceProofVerdict.ExpiredNonce -> refusedProof(proof, "This device's proof is over a nonce that has run out: fetch a fresh nonce and dial again.")
    DeviceProofVerdict.BadSignature -> refusedProof(proof, "This device's proof isn't signed by the key it names.")
    DeviceProofVerdict.Replayed -> refusedProof(proof, "This device's proof was already used: fetch a fresh nonce for every dial.")
    DeviceProofVerdict.Overloaded -> GateAnswer.BackOff("This host is checking too many devices' proofs to check another now: dial again later.", backOff)
}

/**
 * What a proven key's claim to act as a persona comes to (bee#302): [Admitted.Keyed] as that
 * persona for a key the host's graph of it holds valid with a `Valid` pass, or else what the call is
 * told if it comes on no other way. A persona the host has never heard of, or whose graph no longer
 * holds the key, is [PersonaVerdict.Unproven]: it falls through to a `?k=` or loopback. Nothing
 * issues a persona pass yet (#285–#289), so no page comes on this way today.
 */
private fun answerTo(persona: PersonaVerdict): GateAnswer = when (persona) {
    is PersonaVerdict.Proven -> answerTo(persona.pass) { Admitted.Keyed(persona.key, persona.persona) }
    is PersonaVerdict.Unproven -> GateAnswer.Refuse(UNKNOWN_PERSONA)
    PersonaVerdict.TooLarge -> GateAnswer.Refuse("This device's persona sent more than the host reads: reload the page.")
}

private const val UNKNOWN_PERSONA = "This device's persona isn't known here yet: open the page to pair it."

/** What a proven key's [pass] comes to: [keyed] when it is `Valid`, or the refusal saying why not. */
private fun answerTo(pass: GrantVerdict?, keyed: () -> Admitted.Keyed): GateAnswer = when (pass) {
    GrantVerdict.Valid -> GateAnswer.Let(keyed())
    null -> GateAnswer.Refuse("This device's key has no pass here: open the page to pair it.")
    GrantVerdict.UntrustedIssuer -> GateAnswer.Refuse("This device's pass is from another host, not this one: open the page to pair it again.")
    GrantVerdict.BadSignature -> GateAnswer.Refuse("This device's pass isn't signed by this host: open the page to pair it again.")
    GrantVerdict.WrongSubject -> GateAnswer.Refuse("This device's pass was made out to another device: open the page to pair it.")
    GrantVerdict.WrongScope -> GateAnswer.Refuse("This device's pass is for one room, not the whole board: open the page to pair it again.")
    GrantVerdict.Revoked -> GateAnswer.Refuse("This device's pass was revoked: ask someone on the board to pair it again.")
    GrantVerdict.NotYetValid -> GateAnswer.Refuse("This device's pass is dated in the future, as this host's clock has gone back: open the page to pair it again.")
    GrantVerdict.Expired -> GateAnswer.Refuse("This device's pass has expired: open the page to pair it again.")
}

/** [proof]'s refusal, saying [reason], with kuilt's status for it, which every verdict but a proven key has. */
private fun refusedProof(proof: DeviceProofVerdict, reason: String): GateAnswer.Refuse =
    GateAnswer.Refuse(reason, checkNotNull(proof.refusalStatus) { "a proven key is no failed proof" })

/**
 * [SocketGate]'s rule: how a call may open its socket. The default refuses every call, so a gate
 * installed unconfigured fails closed.
 */
internal class SocketGateConfig {
    var answer: suspend (ApplicationCall) -> GateAnswer = { GateAnswer.Refuse("This socket's gate isn't configured.") }
}

/**
 * Refuses, with its status, every call [SocketGateConfig.answer] refuses, and turns away with a 503
 * and a `Retry-After` in whole seconds every call it tells to back off, before the route's handler
 * runs, and puts the [Admitted] verdict on every call it lets through, for the handler to read
 * ([Admitted.of]). A call already answered is left alone: Ktor still routes a call the site gate
 * refused ([installSiteGate]), and it has no origin to check a proof against.
 */
private val SocketGate = createRouteScopedPlugin("BeeSocketGate", ::SocketGateConfig) {
    val answer = pluginConfig.answer
    onCall { call ->
        if (call.isHandled) return@onCall
        when (val decided = answer(call)) {
            is GateAnswer.Let -> call.attributes.put(Admitted.ATTRIBUTE, decided.admitted)
            is GateAnswer.Refuse -> call.respond(decided.status, decided.reason)
            is GateAnswer.BackOff -> {
                call.response.header(HttpHeaders.RetryAfter, ceil(decided.retryAfter.toDouble(DurationUnit.SECONDS)).toLong())
                call.respond(HttpStatusCode.ServiceUnavailable, decided.reason)
            }
        }
    }
}
