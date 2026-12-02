package us.tractat.bee.host

import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import us.tractat.kuilt.identity.DeviceProofGate
import us.tractat.kuilt.identity.DeviceProofVerdict
import us.tractat.kuilt.identity.ProofNonces
import us.tractat.kuilt.websocket.KtorDeviceProof
import us.tractat.kuilt.websocket.deviceProof
import kotlin.io.encoding.Base64
import kotlin.time.Clock

/**
 * How the host checks a device's proof that it holds its key (`docs/architecture/access.md`
 * § The gate, bee#284), on kuilt's device proof (kuilt#3749): a nonce from [serveNonces], a
 * `kuilt/device-proof` statement over it in the dial's query, and the pass beside it, which
 * [GrantTrust][us.tractat.kuilt.identity.GrantTrust] over [identity] must find `Valid`.
 *
 * **One [ProofNonces], a gate per call.** kuilt's [DeviceProofGate] fixes the origins it answers
 * on when it is made, but the host learns its own origin only per call: the port it bound, which a
 * test leaves to the system, and the LAN address a call arrived at. So each call gets a gate whose
 * one audience is the origin [SiteRule.ownOrigin] found for it, which is only ever a name the host
 * goes by. Every gate shares [nonces], so the route issues exactly the nonces every gate accepts.
 *
 * A pass covers the gate only when it covers every room of the host's: [GATE_ROOM] names no room,
 * so a claims room's pass for its own connection is `WrongScope` here.
 *
 * @param identity the host's own key, the one issuer the gate trusts, and its revocations
 * @param nonces the one instance the nonce route issues from and every gate checks against
 * @param clock the wall clock a pass is checked against
 */
class DeviceProofs(val identity: HostIdentity, private val nonces: ProofNonces, private val clock: Clock) {
    /**
     * The verdict on the device proof [call] carries, checked as made out to [origin]; or null when it
     * carries none. A [DeviceProofVerdict.Proven] verdict has spent its nonce.
     */
    internal suspend fun verdict(call: ApplicationCall, origin: String): DeviceProofVerdict? = call.deviceProof(gateAt(origin), clock)

    /**
     * Serves a fresh nonce at [KtorDeviceProof.NONCE_PATH], as kuilt's `deviceProofNonce` does:
     * `text/plain` base64url with no padding, never cached. It needs no key, like the page and
     * pairing: a device fetches one before it can prove anything. [origin] is the call's own
     * origin ([SiteRule.ownOrigin]); the site gate has already refused a call with none.
     */
    internal fun serveNonces(route: Route, origin: (ApplicationCall) -> String?) {
        route.get(KtorDeviceProof.NONCE_PATH) {
            val at = origin(call) ?: return@get call.respond(HttpStatusCode.Forbidden, "This host doesn't go by that name.")
            call.response.header(HttpHeaders.CacheControl, CacheControl.NoStore(null).toString())
            call.respondText(WIRE_BASE64.encode(gateAt(at).issueNonce()), ContentType.Text.Plain)
        }
    }

    private fun gateAt(origin: String): DeviceProofGate = DeviceProofGate(identity.keys, identity.revocations, setOf(origin), nonces, GATE_ROOM)

    companion object {
        /** The room a pass must cover at the gate. No room is named this, so only an `AnyRoomOfIssuer` pass covers it. */
        const val GATE_ROOM: String = "bee/gate"

        /** kuilt's wire encoding for a nonce, a proof and a pass in a URL. */
        private val WIRE_BASE64: Base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

        /** The host's device proofs over [identity], with nonces of their own, fresh each boot. */
        suspend fun open(identity: HostIdentity, clock: Clock): DeviceProofs = DeviceProofs(identity, ProofNonces.create(), clock)
    }
}
