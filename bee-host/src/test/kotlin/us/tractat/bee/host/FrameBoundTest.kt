package us.tractat.bee.host

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import us.tractat.bee.core.BoardId
import us.tractat.bee.core.MAX_FRAME_BYTES
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.test.assertAll
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * The host's WebSocket frame bound ([MAX_FRAME_BYTES]), on a real Netty server with the routes
 * [mountEndpoints] mounts, dialled over a raw socket from loopback so the key gate lets it through.
 *
 * The dialler sends only a frame **header** announcing one byte over the bound, and no body. Ktor
 * checks a header's length against `maxFrameSize` before it allocates the body's buffer
 * (`WebSocketReader.parseLoop`), so a close with code 1009 (too big) in answer to a header alone is
 * the refusal before allocation. Unbounded, the host allocates the announced size and waits for the
 * body, and no close comes: the read times out.
 *
 * A hang-up with no close frame fails too. Before Ktor 3.6.1 the host sometimes dropped its 1009
 * and hung up (bee#58, KTOR-9987 and KTOR-10035); [UpgradedCloseTest] forces that order.
 */
class FrameBoundTest {
    private val clock = { Clock.System.now() }
    private val pairing = Pairing(clock, SecureSecrets(SecureRandom()), memoryKeys())
    private val board = BoardId.mint()
    private val server = embeddedServer(Netty, port = 0, host = "127.0.0.1") {
        mountEndpoints(board, pairing, SiteRule(emptySet()), PeerAddress.DIRECT, ArrivalAddress.DIRECT, PairingDesk(pairing, CompletableDeferred(), Pairing.DWELL, clock, Admitters.WHOEVER_COMES), Invitation.Closed, HostIdentity(InMemoryDeviceKeyStore(), RevocationList.inMemory()))
    }.start(wait = false)
    private val port = runBlocking { server.engine.resolvedConnectors().first().port }

    @AfterTest
    fun stop() = server.stop(gracePeriodMillis = 0, timeoutMillis = 1_000)

    @Test
    fun aFrameHeaderOverTheBoundClosesTheBoardSocketAsTooBig() {
        val close = Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), TIMEOUT_MS)
            socket.soTimeout = TIMEOUT_MS
            val out = socket.getOutputStream()
            val input = DataInputStream(socket.getInputStream())
            out.write(upgrade(port, board).encodeToByteArray())
            out.flush()
            val status = input.readHeaders().lineSequence().first()
            out.write(binaryFrameHeader(MAX_FRAME_BYTES + 1))
            out.flush()
            status to input.awaitClose()
        }
        assertAll(
            { assertTrue(close.first.startsWith("HTTP/1.1 101"), "rig: the board socket upgraded: ${close.first}") },
            { assertEquals(TOO_BIG, close.second.code, "close reason: ${close.second.reason}") },
        )
    }

    private class Close(val code: Int, val reason: String)

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val TOO_BIG = 1009
        const val NO_CLOSE_FRAME = -1
        const val OP_CLOSE = 0x8
        const val PAYLOAD_LEN_16 = 126
        const val PAYLOAD_LEN_64 = 127

        fun upgrade(port: Int, board: BoardId): String {
            val key = Base64.getEncoder().encodeToString(ByteArray(16).also(SecureRandom()::nextBytes))
            return "GET ${BoardRelay.PATH}?peer=probe&${BoardId.PARAM}=$board HTTP/1.1\r\n" +
                "Host: 127.0.0.1:$port\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
        }

        /** A masked, final binary frame's header announcing [length] bytes: what a client sends before the body. */
        fun binaryFrameHeader(length: Long): ByteArray =
            ByteBuffer.allocate(14).put(0x82.toByte()).put((0x80 or PAYLOAD_LEN_64).toByte()).putLong(length).putInt(0x01020304).array()

        /** Reads the HTTP response's head, up to the blank line. */
        fun InputStream.readHeaders(): String {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(read().also { check(it >= 0) { "the host hung up mid-handshake: $head" } }.toChar())
            return head.toString()
        }

        /**
         * Reads the host's frames, skipping pings and the like, until its close frame. A hang-up
         * with no close frame comes back as code -1, naming the frames seen, so it fails the
         * assertion on the code with that message rather than as a bare EOFException.
         */
        fun DataInputStream.awaitClose(): Close {
            val seen = mutableListOf<Int>()
            while (true) {
                val opcode = try {
                    readUnsignedByte() and 0x0F
                } catch (_: EOFException) {
                    return Close(NO_CLOSE_FRAME, "the host hung up with no close frame (bee#58), after opcodes $seen")
                }
                seen += opcode
                val length = when (val short = readUnsignedByte() and 0x7F) {
                    PAYLOAD_LEN_16 -> readUnsignedShort().toLong()
                    PAYLOAD_LEN_64 -> readLong()
                    else -> short.toLong()
                }
                val payload = ByteArray(length.toInt()).also(::readFully)
                if (opcode == OP_CLOSE) {
                    val buffer = ByteBuffer.wrap(payload)
                    return Close(buffer.getShort().toInt() and 0xFFFF, payload.decodeToString(2, payload.size))
                }
            }
        }
    }
}
