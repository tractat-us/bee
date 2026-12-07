package us.tractat.bee.host

import kotlinx.coroutines.test.runTest
import us.tractat.kuilt.test.assertAll
import us.tractat.kuilt.websocket.tls.HostNames
import us.tractat.kuilt.websocket.tls.HostTlsIdentity
import us.tractat.kuilt.websocket.tls.LeafLifetime
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class HostTlsTest {
    private val dataDir: Path = Files.createTempDirectory("bee-host-tls")
    private val clock = FixedClock(Instant.parse("2026-12-07T12:00:00Z"))
    private val names = HostTls.leafNames("alice.local", emptySet(), listOf(ip("192.168.1.20")))

    @AfterTest
    fun cleanUp() {
        dataDir.toFile().deleteRecursively()
    }

    @Test
    fun theCaPermitsOnlyALan() = runTest {
        val authority = HostTls.open(dataDir, names, clock).authority
        assertAll(
            { assertFailsWith<IllegalArgumentException> { authority.issue(HostNames(listOf("example.com"), emptyList()), LeafLifetime.Maximum, clock) } },
            { assertFailsWith<IllegalArgumentException> { authority.issue(HostNames(emptyList(), listOf(ip("8.8.8.8"))), LeafLifetime.Maximum, clock) } },
            { authority.issue(HostNames(listOf("alice.local"), listOf(ip("192.168.1.20"))), LeafLifetime.Maximum, clock) },
        )
    }

    @Test
    fun theLeafNamesWhatTheHostAnswersTo() = runTest {
        val named = HostTls.leafNames("alice.local", emptySet(), listOf(ip("192.168.1.20"), ip("fd12::1")))
        val identity = HostTls.open(dataDir, named, clock)
        val leaf = identity.leafCertificate
        assertAll(
            {
                assertEquals(
                    HostNames(listOf("localhost", "alice.local"), listOf(ip("127.0.0.1"), ip("::1"), ip("192.168.1.20"), ip("fd12::1"))),
                    named,
                )
            },
            { assertEquals(named, identity.names) },
            { assertTrue(leaf.notAfter.time - leaf.notBefore.time <= 825.days.inWholeMilliseconds) },
        )
    }

    @Test
    fun aNameOutsideTheLanIsLeftOffTheLeaf() = runTest {
        val named = HostTls.leafNames(
            "build.corp.example",
            setOf("bee.example.com"),
            listOf(ip("203.0.113.5"), ip("100.64.0.7"), ip("169.254.10.1"), ip("192.168.1.20")),
        )
        val identity = HostTls.open(dataDir, named, clock)
        assertAll(
            { assertEquals(HostNames(listOf("localhost"), listOf(ip("127.0.0.1"), ip("::1"), ip("192.168.1.20"))), named) },
            { assertEquals(named, identity.names) },
        )
    }

    @Test
    fun theIdentityOutlivesARestart() = runTest {
        val first = HostTls.open(dataDir, names, clock)
        val second = HostTls.open(dataDir, names, clock)
        assertAll(
            { assertEquals(first.caPin.encoded, second.caPin.encoded) },
            { assertEquals(first.leafCertificate, second.leafCertificate) },
            { assertEquals(first.caPin, HostTlsIdentity.decode(identityFile().readBytes()).caPin) },
        )
    }

    @Test
    fun aNewAddressReSignsTheLeafUnderTheSameCa() = runTest {
        val before = HostTls.open(dataDir, names, clock)
        val moved = HostTls.leafNames("alice.local", emptySet(), listOf(ip("10.0.0.5")))
        val after = HostTls.open(dataDir, moved, clock)
        val kept = HostTlsIdentity.decode(identityFile().readBytes())
        assertAll(
            { assertEquals(before.caPin, after.caPin) },
            { assertEquals(before.leafCertificate.publicKey, after.leafCertificate.publicKey) },
            { assertTrue(ip("10.0.0.5") in after.names.ipAddresses) },
            { assertFalse(ip("192.168.1.20") in after.names.ipAddresses) },
            { assertEquals(after.leafCertificate, kept.leafCertificate) },
        )
    }

    @Test
    fun aLeafNearItsEndIsReSigned() = runTest {
        val before = HostTls.open(dataDir, names, clock)
        val nearItsEnd = FixedClock(Instant.fromEpochMilliseconds(before.leafCertificate.notAfter.time) - 29.days)
        val after = HostTls.open(dataDir, names, nearItsEnd)
        assertAll(
            { assertNotEquals(before.leafCertificate.notAfter, after.leafCertificate.notAfter) },
            { assertEquals(before.leafCertificate.publicKey, after.leafCertificate.publicKey) },
            { assertEquals(before.caPin, after.caPin) },
        )
    }

    @Test
    fun aDamagedIdentityIsSetAsideAndMintedAfresh() = runTest {
        Files.createDirectories(identityFile().parent)
        identityFile().writeText("not a certificate")
        val identity = HostTls.open(dataDir, names, clock)
        val aside = identityFile().resolveSibling("${HostTls.FILE}.damaged-${clock.now().toEpochMilliseconds()}")
        assertAll(
            { assertEquals(names, identity.names) },
            { assertEquals("not a certificate", aside.readBytes().decodeToString()) },
            { assertEquals(identity.caPin, HostTlsIdentity.decode(identityFile().readBytes()).caPin) },
        )
    }

    @Test
    fun theKeysAreOwnerOnly() = runTest {
        HostTls.open(dataDir, names, clock)
        val dir = dataDir.resolve(HostTls.DIR)
        assertAll(
            { assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir))) },
            { assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(identityFile()))) },
            { assertEquals(listOf(HostTls.FILE), dir.listDirectoryEntries().map { it.name }) },
        )
    }

    private fun identityFile(): Path = dataDir.resolve(HostTls.DIR).resolve(HostTls.FILE)

    private fun ip(literal: String): InetAddress = InetAddress.getByName(literal)

    private class FixedClock(private val instant: Instant) : Clock {
        override fun now(): Instant = instant
    }
}
