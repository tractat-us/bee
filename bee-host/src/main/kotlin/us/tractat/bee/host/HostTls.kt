package us.tractat.bee.host

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.tractat.kuilt.websocket.tls.HostCertificateAuthority
import us.tractat.kuilt.websocket.tls.HostNames
import us.tractat.kuilt.websocket.tls.HostTlsIdentity
import us.tractat.kuilt.websocket.tls.LeafLifetime
import us.tractat.kuilt.websocket.tls.PermittedNames
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

private val log = KotlinLogging.logger {}

/**
 * The certificate a `--lan` host serves off loopback, and the CA a device trusts it by
 * (`docs/architecture/transport.md`). kuilt mints, signs, keeps-as-bytes and pins
 * (`us.tractat.kuilt.websocket.tls`); bee only chooses the leaf's names and keeps the bytes in
 * `<data dir>/tls/identity.pem`, owner-only, beside the pairing keys.
 *
 * `--forget-devices` leaves `tls/` alone: the pin is the host's, not a device's.
 */
object HostTls {
    /** The directory under the data dir that holds the identity. */
    const val DIR: String = "tls"

    /** The file in [DIR] that holds the leaf, the CA and both their keys, as kuilt's PEM. */
    const val FILE: String = "identity.pem"

    /** How long the CA lives: every pin and every browser's trust holds that long. */
    val CA_LIFETIME: Duration = 3650.days

    /** How near its end a leaf is re-signed, on the next start. */
    val RENEW_BEFORE: Duration = 30.days

    /** Where a damaged [FILE] is moved, beside it: `identity.pem.damaged-<epoch ms>`. */
    internal const val DAMAGED_SUFFIX: String = ".damaged-"

    private val OWNER_ONLY_DIR = PosixFilePermissions.fromString("rwx------")

    /**
     * The identity [dataDir] keeps, with a leaf for [names]. It mints a CA and a leaf when there is
     * none, and re-signs the leaf, same key and CA, when [names] changed or the leaf is within
     * [RENEW_BEFORE] of its end. It writes the file back after either.
     *
     * A file that doesn't decode is set aside as `identity.pem.damaged-<epoch ms>`, never deleted,
     * and a new CA is minted: every device that trusted this host must trust it again, and every
     * join link's pin changes. That's logged, and the host still starts.
     *
     * Call it only while holding [dataDir]'s [DataDirLock].
     *
     * @throws IllegalArgumentException when [names] holds a name the CA can't vouch for: [leafNames]
     *   gives only names it can.
     */
    suspend fun open(dataDir: Path, names: HostNames, clock: Clock): HostTlsIdentity = withContext(Dispatchers.IO) {
        val dir = ownerOnlyDir(dataDir.resolve(DIR))
        val file = dir.resolve(FILE)
        val kept = if (Files.exists(file)) decodeOrSetAside(file, clock) else null
        val identity = when {
            kept == null -> mint(names, clock)
            kept.needsReissue(names, clock, RENEW_BEFORE) -> kept.reissue(names, LeafLifetime.Maximum, clock)
            else -> return@withContext kept
        }
        writeOwnerOnly(file, identity.encode().decodeToString())
        identity
    }

    /**
     * The names a `--lan` host's leaf carries: what a device on the LAN dials it by, and nothing a
     * LAN CA can't vouch for. DNS `localhost`, plus [machineName] and each of [extraNames] that ends
     * in `.local` and is a DNS name kuilt takes; IP `127.0.0.1` and `::1`, plus each of [addresses]
     * that is site-local IPv4 (10/8, 172.16/12, 192.168/16) or IPv6 unique-local (fc00::/7). The
     * rest, a corporate name, a public, CGNAT or link-local address, are left off, so the CA still
     * signs and the host still starts.
     */
    // TODO(kuilt#4242): filter with PermittedNames.LocalNetwork itself once it can say what it
    //  permits; until then this mirrors its names and ranges.
    fun leafNames(machineName: String, extraNames: Set<String>, addresses: List<InetAddress>): HostNames {
        val dns = listOf(LOCALHOST) + (listOf(machineName) + extraNames)
            .map(String::lowercase)
            .filter { it.endsWith(LOCAL_SUFFIX) && isDnsName(it) }
        val ips = LOOPBACKS + addresses.filter(::isPrivate).map { InetAddress.getByAddress(it.address) }
        return HostNames(dns.distinct(), ips.distinct())
    }

    private fun mint(names: HostNames, clock: Clock): HostTlsIdentity {
        val local = names.dnsNames.firstOrNull { it.endsWith(LOCAL_SUFFIX) }
        val commonName = if (local == null) COMMON_NAME else "$COMMON_NAME $local"
        val authority = HostCertificateAuthority.mint(commonName, PermittedNames.LocalNetwork, CA_LIFETIME, clock)
        log.info { "Minted this host's TLS certificate authority, \"$commonName\", pin ${authority.pin}." }
        return authority.issue(names, LeafLifetime.Maximum, clock)
    }

    private fun decodeOrSetAside(file: Path, clock: Clock): HostTlsIdentity? = try {
        HostTlsIdentity.decode(Files.readAllBytes(file))
    } catch (e: IllegalArgumentException) {
        val aside = file.resolveSibling("${file.fileName}$DAMAGED_SUFFIX${clock.now().toEpochMilliseconds()}")
        Files.move(file, aside, StandardCopyOption.ATOMIC_MOVE)
        log.warn(e) {
            "$file doesn't read as this host's TLS identity, so the host mints a new certificate authority. " +
                "Every device that trusted this host must trust it again, and every join link changes. " +
                "The old file is kept in $aside."
        }
        null
    }

    private fun ownerOnlyDir(dir: Path): Path {
        Files.createDirectories(dir)
        if ("posix" in dir.fileSystem.supportedFileAttributeViews()) Files.setPosixFilePermissions(dir, OWNER_ONLY_DIR)
        return dir
    }

    private const val COMMON_NAME = "bee host"
    private const val LOCALHOST = "localhost"
    private const val LOCAL_SUFFIX = ".local"
    private val LOOPBACKS: List<InetAddress> = listOf("127.0.0.1", "::1").map(InetAddress::getByName)

    /** Whether kuilt's [HostNames] takes [name] as a DNS name. */
    private fun isDnsName(name: String): Boolean = try {
        HostNames(listOf(name), emptyList())
        true
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun isPrivate(address: InetAddress): Boolean = when (address) {
        is Inet4Address -> address.isSiteLocalAddress
        is Inet6Address -> address.address[0].toInt() and 0xFE == 0xFC
        else -> false
    }
}
