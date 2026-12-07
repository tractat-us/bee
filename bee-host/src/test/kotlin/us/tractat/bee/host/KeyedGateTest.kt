package us.tractat.bee.host

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLParameter
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.close
import kotlinx.coroutines.CompletableDeferred
import org.slf4j.LoggerFactory
import us.tractat.bee.core.BoardId
import us.tractat.bee.core.PairingWire
import us.tractat.bee.mcp.Admitted
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.DeviceProof
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.identity.GrantAuthority
import us.tractat.kuilt.identity.GrantScope
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.ProofNonces
import us.tractat.kuilt.test.assertAll
import us.tractat.kuilt.websocket.DeviceProofDialer
import us.tractat.kuilt.websocket.KtorDeviceProof
import java.security.SecureRandom
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource

/**
 * The gate's four ways on (`docs/architecture/access.md` § The gate, bee#284), on the host's real
 * endpoints in memory, mounted as [LanKeyGateTest] mounts them: each call names its peer in
 * [TEST_PEER], and arrives at loopback or at the laptop's [LAPTOP] on [PORT].
 *
 * A device proves its key as a page will: kuilt's [DeviceProofDialer] fetches a nonce from the
 * host's nonce route, signs a proof over it for the URL it dials, and adds the pass it holds from
 * the host. Each gated route gets a [PROBE] below it, on the node the gate is installed on, which
 * answers the gate's [Admitted] verdict, so a test sees not just that a call came on but how.
 */
class KeyedGateTest {
    private val secrets = SecureSecrets(SecureRandom())
    private val identity = memoryIdentity()

    /** A LAN board ([JoinLink.Admits]), or a hosted one: the join link admits no one and no call is local. */
    private enum class Board { Lan, Hosted }

    private class Rig(val client: HttpClient, val keys: HostKeys, val board: Board, private val issuer: DidKey) {
        val origin: String = if (board == Board.Hosted) "https://$PUBLIC" else "http://$LAPTOP:$PORT"

        fun HttpRequestBuilder.from(peer: String) {
            header(TEST_PEER, peer)
            header(HttpHeaders.Host, if (board == Board.Hosted) PUBLIC else if (isLoopback(peer)) "127.0.0.1:$PORT" else "$LAPTOP:$PORT")
        }

        /** What the gate says of a call to [path]'s probe from [peer] with [query]: its verdict, or why it was refused. */
        suspend fun probe(path: String, query: String, peer: String = LAN): Pair<HttpStatusCode, String> {
            val response = probed(path, query, peer)
            return response.status to response.bodyAsText()
        }

        /** The whole response to a call to [path]'s probe from [peer] with [query], headers and all. */
        suspend fun probed(path: String, query: String, peer: String = LAN): HttpResponse = client.get("$path/$PROBE?$query") { from(peer) }

        /**
         * The query a device holding [device] adds to a dial to [path] at [at], as a page's dialer
         * makes it: a fresh proof, and the pass it holds from this host that covers the gate, if any.
         */
        suspend fun proofQuery(device: DeviceKeyStore, path: String, at: String = origin): String {
            val dialer = DeviceProofDialer(device, issuer, DeviceProofs.GATE_ROOM) { nonce() }
            return dialer.dialContext("$at$path").queryParams.entries.joinToString("&") { (k, v) -> "$k=${v.encodeURLParameter()}" }
        }

        /**
         * The query a page acting as [joiner]'s persona adds to a dial to [path], as kuilt's hub
         * dialer makes it: a version 2 proof naming the persona, and the pass it holds from this host
         * on the persona or its key, if any.
         */
        suspend fun personaQuery(joiner: PersonaJoiner, path: String): String {
            val dialer = DeviceProofDialer(joiner.keys, issuer, DeviceProofs.GATE_ROOM) { nonce() }
            val dial = dialer.hubDialContext("$origin$path", joiner.actAs, "probe")
            return dial.dialContext.queryParams.entries.joinToString("&") { (k, v) -> "$k=${v.encodeURLParameter()}" }
        }

        /** A fresh proof for [path] beside [pass], which the dialer would never present: another host's, or one for another room. */
        suspend fun presenting(pass: Grant, device: DeviceKeyStore, path: String): String = presenting(pass.wire, device, path)

        /** A fresh proof for [path] beside [pass] as it goes on the wire, tampered or not. */
        suspend fun presenting(pass: ByteArray, device: DeviceKeyStore, path: String): String = withProof(signed(device, path, nonce()), pass)

        /** The wire form of a proof by [device] for [path] over the nonce [over], made out to this host. */
        suspend fun signed(device: DeviceKeyStore, path: String, over: ByteArray): ByteArray =
            DeviceProof.sign(device.deviceKey(), origin, path, over).wire

        /** The query that carries [proof] and [pass], whatever their bytes. */
        fun withProof(proof: ByteArray, pass: ByteArray): String = "kuilt-proof=${WIRE.encode(proof)}&kuilt-pass=${WIRE.encode(pass)}"

        suspend fun nonceResponse(): HttpResponse = client.get(KtorDeviceProof.NONCE_PATH) { from(LAN) }

        suspend fun nonce(): ByteArray = WIRE.decode(nonceResponse().bodyAsText())
    }

    private fun gated(
        board: Board = Board.Lan,
        owner: DeviceKey? = null,
        nonces: suspend () -> ProofNonces = { ProofNonces.create() },
        test: suspend ApplicationTestBuilder.(Rig) -> Unit,
    ) = testApplication {
        val joinLink = if (board == Board.Hosted) JoinLink.Off else JoinLink.Admits
        val keys = HostKeys.boot(MemoryKeyStore(), secrets, KeyReset.Keep, joinLink, held = setOfNotNull(owner))
        val pairing = Pairing({ Clock.System.now() }, secrets, keys)
        val proofs = DeviceProofs(identity, nonces(), Clock.System)
        val site = if (board == Board.Hosted) SiteRule(emptySet(), setOf(PublicUrl.parse("https://$PUBLIC"))) else SiteRule(emptySet())
        val peers = PeerAddress { call ->
            val peer = requireNotNull(call.request.headers[TEST_PEER]) { "rig: no $TEST_PEER header" }
            if (board == Board.Hosted) Caller.forwarded(peer) else Caller.byPeer(peer)
        }
        val arrivals = ArrivalAddress { call -> Arrival(if (isLoopback(call.request.headers[TEST_PEER].orEmpty())) "127.0.0.1" else LAPTOP, PORT, "http") }
        application {
            val desk = PairingDesk(pairing, CompletableDeferred(), Pairing.DWELL, { Clock.System.now() }, Admitters.WHOEVER_COMES)
            mountEndpoints(BOARD_ID, pairing, site, peers, arrivals, desk, Invitation.Closed, proofs)
            routing {
                for (gated in GATED) {
                    route(gated) { get(PROBE) { call.respondText(Admitted.of(call).toString()) } }
                }
            }
        }
        test(Rig(createClient { install(WebSockets) }, keys, board, identity.keys.deviceKey().id))
    }

    /** A device key store holding a pass from the host, on [scope]. */
    private suspend fun deviceWithPass(scope: GrantScope = GrantScope.AnyRoomOfIssuer, issuer: DeviceKeyStore = identity.keys): InMemoryDeviceKeyStore =
        InMemoryDeviceKeyStore().also { device ->
            device.keepGrant(Grant.issue(issuer.deviceKey(), device.deviceKey().id, scope, issuedAt = ISSUED, notAfter = Grant.NO_EXPIRY))
        }

    /** A device holding one persona, whose key holds a pass from the host on the persona, for every room of the host's. */
    private suspend fun personaWithPass(): PersonaJoiner = PersonaJoiner.mint(Random(302)).also { joiner ->
        val pass = Grant.issue(
            identity.keys.deviceKey(),
            GrantAuthority.Key(identity.keys.deviceKey().id),
            GrantSubject.Persona(joiner.persona),
            GrantScope.AnyRoomOfIssuer,
            issuedAt = ISSUED,
            notAfter = Grant.NO_EXPIRY,
        )
        joiner.keys.keepGrant(pass)
    }

    /** The host hears [joiner]'s persona, as its claims room does once a link acting as it is admitted (bee#302). */
    private suspend fun heard(joiner: PersonaJoiner) {
        val graph = assertNotNull(joiner.actAs.personas.graph(joiner.persona), "rig: the joiner holds its graph")
        assertNotNull(identity.personas.merge(joiner.persona, graph.statements, presenterAdmitted = true, now = ISSUED), "rig: the host takes the graph")
    }

    /** A version 2 proof naming a persona the host holds, with a pass on it, comes on as that persona (bee#302). */
    @Test
    fun aPersonaTheHostKnowsComesOnKeyedAsItsPersona() = gated { rig ->
        val joiner = personaWithPass().also { heard(it) }
        val keyed = "Keyed(${joiner.actAs.persona.key.id.value}, ${joiner.persona.value})"
        val verdicts = GATED.associateWith { path -> rig.probe(path, query(path, rig.personaQuery(joiner, "$path/$PROBE"))) }
        assertAll(*GATED.map { path -> { assertEquals(HttpStatusCode.OK to keyed, verdicts.getValue(path), path) } }.toTypedArray())
    }

    /**
     * The gate decides before a link sends its graph, so a persona the host has never heard of is
     * unproven there: it falls through to a `?k=`, and with none it is refused, saying so.
     */
    @Test
    fun aPersonaTheHostHasNeverHeardOfFallsThrough() = gated { rig ->
        val path = BoardRelay.PATH
        val probe = "$path/$PROBE"
        val stranger = personaWithPass()
        val withLink = rig.probe(path, query(path, "${rig.personaQuery(stranger, probe)}&k=${rig.keys.join.value}"))
        val alone = rig.probe(path, query(path, rig.personaQuery(stranger, probe)))
        assertAll(
            { assertEquals(HttpStatusCode.OK to "JoinLink", withLink, "with the join link's key") },
            { assertEquals(HttpStatusCode.Forbidden to "This device's persona isn't known here yet: open the page to pair it.", alone, "with no key") },
        )
    }

    /** A proof that names no persona is a device's, as before personas: it comes on as its key, naming none. */
    @Test
    fun aProofNamingNoPersonaComesOnKeyedAsItsDevice() = gated { rig ->
        val device = deviceWithPass()
        val path = BoardRelay.PATH
        assertEquals(HttpStatusCode.OK to "Keyed(${device.deviceKey().id.value})", rig.probe(path, query(path, rig.proofQuery(device, "$path/$PROBE"))))
    }

    /**
     * Protocol 17 (tractat-us/kuilt#4216) dropped the version 1 proof, so a page from an older
     * build is told to reload rather than let on or told its nonce is stale. [V1_PROOF] is a proof
     * kuilt 0.7.0-dev.2225's `DeviceProof.sign` wrote, which that build read as well-formed and
     * refused 401 for its nonce, one this host never issued; here it doesn't decode at all.
     */
    @Test
    fun aDeviceProofV1IsRefusedAsMalformed() = gated { rig ->
        val path = BoardRelay.PATH
        val v1 = WIRE.decode(V1_PROOF)
        val answer = rig.probe(path, query(path, "kuilt-proof=$V1_PROOF"))
        assertAll(
            { assertEquals(1, v1[V1_VERSION_OFFSET].toInt(), "the fixture: a version 1 layout") },
            { assertEquals(HttpStatusCode.BadRequest to "This device's proof or pass can't be read: reload the page.", answer) },
        )
    }

    @Test
    fun aProvenKeyWithTheHostsPassIsKeyedOnEveryPath() = gated { rig ->
        val device = deviceWithPass()
        val keyed = "Keyed(${device.deviceKey().id.value})"
        val verdicts = GATED.associateWith { path -> rig.probe(path, query(path, rig.proofQuery(device, "$path/$PROBE"))) }
        assertAll(*GATED.map { path -> { assertEquals(HttpStatusCode.OK to keyed, verdicts.getValue(path), path) } }.toTypedArray())
    }

    /** The probes see the verdict; this sees the sockets themselves open on a proof, with no `?k=`. */
    @Test
    fun aKeyedDeviceOpensTheBoardAndClaimsSockets() = gated { rig ->
        val device = deviceWithPass()
        val board = rig.opens(BoardRelay.PATH, device)
        val claims = rig.opens(BeeHost.CLAIMS_PATH, device)
        val noPass = rig.opens(BoardRelay.PATH, InMemoryDeviceKeyStore())
        assertAll(
            { assertEquals(true, board, "the board socket") },
            { assertEquals(true, claims, "the claims socket") },
            { assertEquals(false, noPass, "control: a proven key with no pass") },
        )
    }

    /** A proven key whose pass isn't good is told which way the pass fell short (bee#305), one case per kuilt `GrantVerdict`. */
    @Test
    fun aProvenKeyWithoutAGoodPassIsRefusedSayingWhy() = gated { rig ->
        val path = BoardRelay.PATH
        val host = identity.keys.deviceKey()
        val good = deviceWithPass()
        val revoked = deviceWithPass().also { identity.revocations.revoke(it.deviceKey().id, notBefore = ISSUED + 1) }
        val foreign = deviceWithPass(issuer = InMemoryDeviceKeyStore())
        val oneRoom = deviceWithPass(GrantScope.Room("claims-1"))
        val device = InMemoryDeviceKeyStore()
        val now = Clock.System.now().toEpochMilliseconds()
        val forged = good.grants().single().wire.also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        val someoneElses = Grant.issue(host, InMemoryDeviceKeyStore().deviceKey().id, GrantScope.AnyRoomOfIssuer, ISSUED, Grant.NO_EXPIRY)
        val ahead = Grant.issue(host, device.deviceKey().id, GrantScope.AnyRoomOfIssuer, now + 1.days.inWholeMilliseconds, Grant.NO_EXPIRY)
        val lapsed = Grant.issue(host, device.deviceKey().id, GrantScope.AnyRoomOfIssuer, ISSUED, ISSUED + 1)
        val probe = "$path/$PROBE"
        val cases = mapOf(
            "no pass" to rig.proofQuery(InMemoryDeviceKeyStore(), probe),
            "another host's pass" to rig.presenting(foreign.grants().single(), foreign, probe),
            "a pass whose signature was changed" to rig.presenting(forged, good, probe),
            "another device's pass" to rig.presenting(someoneElses, device, probe),
            "a pass for one claims room" to rig.presenting(oneRoom.grants().single(), oneRoom, probe),
            "a revoked device's pass" to rig.proofQuery(revoked, probe),
            "a pass dated tomorrow" to rig.presenting(ahead, device, probe),
            "an expired pass" to rig.presenting(lapsed, device, probe),
        ).mapValues { (_, proof) -> rig.probe(path, query(path, proof)) }
        val control = rig.probe(path, query(path, rig.proofQuery(good, probe))).first
        val refused = { reason: String -> HttpStatusCode.Forbidden to reason }
        assertAll(
            { assertEquals(HttpStatusCode.OK, control, "rig: a good pass admits") },
            { assertEquals(refused("This device's key has no pass here: open the page to pair it."), cases.getValue("no pass")) },
            {
                assertEquals(
                    refused("This device's pass is from another host, not this one: open the page to pair it again."),
                    cases.getValue("another host's pass"),
                )
            },
            {
                assertEquals(
                    refused("This device's pass isn't signed by this host: open the page to pair it again."),
                    cases.getValue("a pass whose signature was changed"),
                )
            },
            { assertEquals(refused("This device's pass was made out to another device: open the page to pair it."), cases.getValue("another device's pass")) },
            {
                assertEquals(
                    refused("This device's pass is for one room, not the whole board: open the page to pair it again."),
                    cases.getValue("a pass for one claims room"),
                )
            },
            { assertEquals(refused("This device's pass was revoked: ask someone on the board to pair it again."), cases.getValue("a revoked device's pass")) },
            {
                assertEquals(
                    refused("This device's pass is dated in the future, as this host's clock has gone back: open the page to pair it again."),
                    cases.getValue("a pass dated tomorrow"),
                )
            },
            { assertEquals(refused("This device's pass has expired: open the page to pair it again."), cases.getValue("an expired pass")) },
        )
    }

    /**
     * A proof that fails is told why (bee#305), with kuilt's `refusalStatus` for it: 400 for one
     * that can't be read, 401 for the rest. One case per `DeviceProofVerdict` that refuses: all but `Overloaded`.
     */
    @Test
    fun aProofAdmitsOnceAndOnlyAtThisHostAndAFailedOneSaysWhy() = gated { rig ->
        val path = BoardRelay.PATH
        val probe = "$path/$PROBE"
        val device = deviceWithPass()
        val pass = device.grants().single().wire
        val proof = query(path, rig.proofQuery(device, probe))
        val first = rig.probe(path, proof).first
        val replayed = rig.probe(path, proof)
        // A server relaying this host's nonce gets a proof made out to itself, which this host refuses.
        val relayed = rig.probe(path, query(path, rig.proofQuery(device, probe, at = "http://evil.example:$PORT")))
        val otherPath = rig.probe(path, query(path, rig.proofQuery(device, "${BeeHost.CLAIMS_PATH}/$PROBE")))
        val unread = rig.probe(path, query(path, rig.withProof(byteArrayOf(1, 2, 3), pass)))
        val elsewhere = rig.probe(path, query(path, rig.withProof(rig.signed(device, probe, ProofNonces.create().issue()), pass)))
        val forged = rig.signed(device, probe, rig.nonce()).also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        val unsigned = rig.probe(path, query(path, rig.withProof(forged, pass)))
        assertAll(
            { assertEquals(HttpStatusCode.OK, first, "rig: the proof admits once") },
            { assertEquals(HttpStatusCode.Unauthorized to "This device's proof was already used: fetch a fresh nonce for every dial.", replayed) },
            { assertEquals(HttpStatusCode.Unauthorized to "This device's proof was made out to another address or path, not this one.", relayed) },
            {
                assertEquals(
                    HttpStatusCode.Unauthorized to "This device's proof was made out to another address or path, not this one.",
                    otherPath,
                    "a proof for another path",
                )
            },
            { assertEquals(HttpStatusCode.BadRequest to "This device's proof or pass can't be read: reload the page.", unread) },
            {
                assertEquals(
                    HttpStatusCode.Unauthorized to
                        "This device's proof is over a nonce this host didn't issue, or issued before it restarted: fetch a fresh nonce and dial again.",
                    elsewhere,
                    "a nonce another host issued",
                )
            },
            { assertEquals(HttpStatusCode.Unauthorized to "This device's proof isn't signed by the key it names.", unsigned) },
        )
    }

    /** A proof over a nonce that ran out before the dial, on a clock the test moves: the nonce's, and the wall's beside it. */
    @Test
    fun aProofOverANonceThatRanOutSaysFetchAFreshOne() {
        val time = SteppedTime()
        gated(nonces = { ProofNonces.create(ttl = TTL, timeSource = time.source, clock = time) }) { rig ->
            val path = BoardRelay.PATH
            val probe = "$path/$PROBE"
            val device = deviceWithPass()
            val late = rig.proofQuery(device, probe)
            time.advance(TTL)
            val expired = rig.probe(path, query(path, late))
            val fresh = rig.probe(path, query(path, rig.proofQuery(device, probe))).first
            assertAll(
                { assertEquals(HttpStatusCode.OK, fresh, "control: a fresh nonce, at the same time") },
                { assertEquals(HttpStatusCode.Unauthorized to "This device's proof is over a nonce that has run out: fetch a fresh nonce and dial again.", expired) },
            )
        }
    }

    /**
     * kuilt's `Overloaded`, the host's spent nonces full, means back off, not no: a 503 with a
     * `Retry-After` of the nonces' lifetime, by when every spent one has run out. It is no refusal
     * on its own either: a key in `?k=` still comes on.
     */
    @Test
    fun aHostWhoseSpentNoncesAreFullSaysBackOffWith503() = gated(nonces = { ProofNonces.create(ttl = BUSY_TTL, capacity = 1) }) { rig ->
        val path = BoardRelay.PATH
        val probe = "$path/$PROBE"
        val device = deviceWithPass()
        val paired = secrets.key().also(rig.keys::add)
        val first = rig.probe(path, query(path, rig.proofQuery(device, probe))).first
        val busy = rig.probed(path, query(path, rig.proofQuery(device, probe)))
        val busyBody = busy.bodyAsText()
        val withKey = rig.probe(path, query(path, "${rig.proofQuery(device, probe)}&k=${paired.value}"))
        assertAll(
            { assertEquals(HttpStatusCode.OK, first, "rig: the one proof the host can hold fills its spent nonces") },
            { assertEquals(HttpStatusCode.ServiceUnavailable, busy.status) },
            { assertEquals("This host is checking too many devices' proofs to check another now: dial again later.", busyBody) },
            { assertEquals("91", busy.headers[HttpHeaders.RetryAfter], "the nonces' lifetime, rounded up to whole seconds") },
            { assertEquals(HttpStatusCode.OK to "Token", withKey, "a key still comes on past a busy proof") },
        )
    }

    /** Bearer keys still work: each is a [Admitted.Token] but the join link's, and a key decides before loopback does. */
    @Test
    fun onALanBoardEveryKeyButTheJoinLinksIsATokenOnEveryPath() = gated { rig ->
        val paired = secrets.key().also(rig.keys::add)
        val join = rig.keys.join
        val verdicts = GATED.associateWith { path ->
            listOf(
                rig.probe(path, query(path, "k=${paired.value}")),
                rig.probe(path, query(path, "k=${join.value}")),
                rig.probe(path, query(path, ""), peer = "127.0.0.1"),
                rig.probe(path, query(path, "k=${join.value}"), peer = "127.0.0.1"),
                rig.probe(path, query(path, "")),
            )
        }
        assertAll(
            *GATED.flatMap { path ->
                val (token, joinLink, local, joinOnLoopback, keyless) = verdicts.getValue(path)
                listOf(
                    { assertEquals(HttpStatusCode.OK to "Token", token, "$path: a paired device's key") },
                    { assertEquals(HttpStatusCode.OK to "JoinLink", joinLink, "$path: the join link's key") },
                    { assertEquals(HttpStatusCode.OK to "Local", local, "$path: loopback, no key") },
                    { assertEquals(HttpStatusCode.OK to "JoinLink", joinOnLoopback, "$path: the join link's key, on loopback") },
                    { assertEquals(HttpStatusCode.Forbidden, keyless.first, "$path: the LAN, no key") },
                )
            }.toTypedArray(),
        )
    }

    /**
     * A proof that fails, or proves a key with no pass, is no refusal on its own: the call still
     * comes on by a `?k=` key or by loopback. A good proof decides first, even beside a key.
     */
    @Test
    fun aProofThatDoesNotAdmitFallsThroughAndAGoodOneDecidesFirst() = gated { rig ->
        val path = BoardRelay.PATH
        val probe = "$path/$PROBE"
        val paired = secrets.key().also(rig.keys::add)
        val join = rig.keys.join
        val good = deviceWithPass()
        val spent = rig.proofQuery(good, probe).also { rig.probe(path, query(path, it)) }
        val keyed = "Keyed(${good.deviceKey().id.value})"
        val loopbackOrigin = "http://127.0.0.1:$PORT"
        val verdicts = mapOf(
            "a pass-less proof and a paired key" to rig.probe(path, query(path, "${rig.proofQuery(InMemoryDeviceKeyStore(), probe)}&k=${paired.value}")),
            "a replayed proof and the join link's key" to rig.probe(path, query(path, "$spent&k=${join.value}")),
            "a proof for another origin, from loopback" to rig.probe(path, query(path, rig.proofQuery(good, probe)), peer = "127.0.0.1"),
            "a pass-less proof, from loopback" to rig.probe(path, query(path, rig.proofQuery(InMemoryDeviceKeyStore(), probe, at = loopbackOrigin)), peer = "127.0.0.1"),
            "a good proof and a paired key" to rig.probe(path, query(path, "${rig.proofQuery(good, probe)}&k=${paired.value}")),
        )
        assertAll(
            { assertEquals(HttpStatusCode.OK to "Token", verdicts.getValue("a pass-less proof and a paired key")) },
            { assertEquals(HttpStatusCode.OK to "JoinLink", verdicts.getValue("a replayed proof and the join link's key")) },
            { assertEquals(HttpStatusCode.OK to "Local", verdicts.getValue("a proof for another origin, from loopback")) },
            { assertEquals(HttpStatusCode.OK to "Local", verdicts.getValue("a pass-less proof, from loopback")) },
            { assertEquals(HttpStatusCode.OK to keyed, verdicts.getValue("a good proof and a paired key"), "a good proof decides before a key") },
        )
    }

    /**
     * Ktor routes a call the site gate refused all the same, so the socket gate must leave it be:
     * it has no origin to check a proof against, and asking for one throws after the 403 is sent.
     */
    @Test
    fun aCallTheSiteGateRefusedGetsItsRefusalAndNothingElse() = gated { rig ->
        val logged = ListAppender<ILoggingEvent>().apply { start() }
        val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
        root.addAppender(logged)
        val refusals = try {
            GATED.associateWith { path ->
                val response = rig.client.get("$path/$PROBE?${query(path, "")}") {
                    with(rig) { from(LAN) }
                    header(HttpHeaders.Origin, "http://evil.example")
                }
                response.status to response.bodyAsText()
            }
        } finally {
            root.detachAppender(logged)
        }
        val expected = HttpStatusCode.Forbidden to "Only the board's own page may call this host, not one from http://evil.example."
        assertAll(
            *GATED.map { path -> { assertEquals(expected, refusals.getValue(path), path) } }.toTypedArray(),
            { assertEquals(emptyList(), logged.list.filter { it.level == Level.ERROR }.map { it.formattedMessage }, "errors logged") },
        )
    }

    @Test
    fun onAHostedBoardTheOwnerKeyIsATokenAndAProofStillAdmits() = gated(Board.Hosted, owner = OWNER) { rig ->
        val device = deviceWithPass()
        val verdicts = GATED.associateWith { path ->
            listOf(
                rig.probe(path, query(path, "k=${OWNER.value}")),
                rig.probe(path, query(path, rig.proofQuery(device, "$path/$PROBE"))).first,
                rig.probe(path, query(path, "k=${rig.keys.join.value}")).first,
                rig.probe(path, query(path, ""), peer = "127.0.0.1").first,
            )
        }
        assertAll(
            *GATED.flatMap { path ->
                val (owner, keyed, join, loopback) = verdicts.getValue(path)
                listOf(
                    { assertEquals(HttpStatusCode.OK to "Token", owner, "$path: the owner key") },
                    { assertEquals(HttpStatusCode.OK, keyed, "$path: a proven key, made out to the public URL") },
                    { assertEquals(HttpStatusCode.Forbidden, join, "$path: the join link admits no one") },
                    { assertEquals(HttpStatusCode.Forbidden, loopback, "$path: loopback grants nothing") },
                )
            }.toTypedArray(),
        )
    }

    @Test
    fun theNonceNeedsNoKeyAndIsNeverCached() = gated { rig ->
        val response = rig.nonceResponse()
        val nonce = WIRE.decode(response.bodyAsText())
        assertAll(
            { assertEquals(HttpStatusCode.OK, response.status) },
            { assertEquals("no-store", response.headers[HttpHeaders.CacheControl]) },
            { assertEquals(ProofNonces.NONCE_SIZE, nonce.size) },
        )
    }

    /**
     * Whether a WebSocket to [path] opened on a fresh proof by [device]. A failed dial has spent its
     * nonce, so the probe that checks the gate refused it proves afresh: reusing the dial's query
     * would always meet `Replayed`, and so a 401, whatever broke the dial. The one refusal this
     * checks for, a proven key with no pass, is the gate's 403.
     */
    private suspend fun Rig.opens(path: String, device: DeviceKeyStore): Boolean = try {
        client.webSocket("$path?${query(path, proofQuery(device, path))}", request = { from(LAN) }) { close() }
        true
    } catch (@Suppress("TooGenericExceptionCaught") refused: Exception) {
        val status = probe(path, query(path, proofQuery(device, "$path/$PROBE"))).first
        check(status == HttpStatusCode.Forbidden) { "the dial failed, but its probe got $status, not the gate's 403: $refused" }
        false
    }

    /**
     * The nonces' time [source] and the wall clock beside it, which [advance] moves together:
     * moved apart, the nonces would start afresh, and every nonce would be unknown, not run out.
     */
    private class SteppedTime : Clock {
        val source = TestTimeSource()
        private val start = Clock.System.now()
        private var moved = Duration.ZERO

        override fun now(): Instant = start + moved

        fun advance(by: Duration) {
            source += by
            moved += by
        }
    }

    private companion object {
        const val TEST_PEER = "X-Bee-Test-Peer"
        const val PROBE = "gate-probe"
        const val LAN = "192.168.1.20"
        const val LAPTOP = "192.168.1.5"
        const val PORT = 8233
        const val PUBLIC = "board.example"
        const val ISSUED = 1_700_000_000_000L

        /** How long the host's nonces stay good, where a test sets it. */
        val TTL = 90.seconds

        /** A lifetime that isn't whole seconds, so `Retry-After` must round up, never down. */
        val BUSY_TTL = 90.5.seconds

        val BOARD_ID = BoardId.mint()
        val OWNER = DeviceKey("the-owner-key-from-BEE_OWNER_KEY")
        val GATED = listOf(BoardRelay.PATH, BeeHost.CLAIMS_PATH, BeeHost.MCP_PATH)
        val WIRE: Base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

        /** A version 1 device proof, as kuilt 0.7.0-dev.2225 signed it, by a throwaway key over a nonce no host issued. */
        const val V1_PROOF =
            "ABJrdWlsdC9kZXZpY2UtcHJvb2YBACECOSmj7LTx3MRXTrnSmyZuVra0sxrkx810eWIUUpZ6EbQAF2h0dHA6Ly8xOTIuMTY4LjEuNTo4MjMzABQv" +
                "d3MvYm9hcmQvZ2F0ZS1wcm9iZQAgAAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8AAEFF41jdQEbkGVqeCK20mhdAWGIMNcLn6zUVD2OF" +
                "0-OvDeOZCpe8XLcTcaMJ1U1Cs7sEDyMnqjsRA1AEf_fPPu0"

        /** Where a layout's version byte sits: after the two-byte length and the 18 bytes of `kuilt/device-proof`. */
        const val V1_VERSION_OFFSET = 20

        /** [extra] after what [path] needs: the board and claims sockets name their board, and kuilt's looms read `peer`. */
        fun query(path: String, extra: String): String {
            val base = if (path == BeeHost.MCP_PATH) "" else "peer=probe&${BoardId.PARAM}=$BOARD_ID"
            return listOf(base, extra).filter { it.isNotEmpty() }.joinToString("&")
        }
    }
}
