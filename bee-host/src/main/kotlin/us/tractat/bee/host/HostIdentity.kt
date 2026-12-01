package us.tractat.bee.host

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.platform
import us.tractat.kuilt.store.FileChannelDurableStore
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.time.Instant

private val log = KotlinLogging.logger("us.tractat.bee.host.HostIdentity")

/**
 * The host's own key and the keys it no longer lets back in on an old pass, both under its data dir
 * (`docs/architecture/access.md` § Device keys and passes, bee#290).
 *
 * [keys] and [revocations] are the claims room's own: it signs every pass it hands out with [keys],
 * and checks a pass back in against [revocations] (`ClaimsPassTest`). Later, the socket gate reads
 * the same list.
 *
 * The two go in opposite directions when lost (kuilt's [RevocationList]). Losing [keys] makes every
 * pass the host issued `UntrustedIssuer`, which is safe, and is what `--forget-devices` does
 * ([KeyReset.ForgetDevices]). Losing [revocations] lets a revoked device back on its old pass, so no
 * reset touches them.
 */
class HostIdentity internal constructor(
    /** The host's own key: made on the first call that needs it, the same across restarts. */
    val keys: DeviceKeyStore,
    /** Every device revoked on this host, kept across restarts. */
    val revocations: RevocationList,
) {
    companion object {
        /** The host's key, as kuilt's platform store keeps it: `<dataDir>/identity/`. */
        const val KEY_APP_ID: String = "identity"

        /** The revocation list's store: `<dataDir>/revocations/`. */
        const val REVOCATIONS_DIR: String = "revocations"

        /** Where [KeyReset.ForgetDevices] moves a key it forgets: `identity.forgotten-<epoch ms>`, beside it. */
        internal const val FORGOTTEN_SUFFIX: String = ".forgotten-"

        /**
         * The identity [dataDir] keeps, after [reset]. [KeyReset.ForgetDevices] first moves the key's
         * directory aside, never deleting it, so the host makes a new key and every pass it issued
         * before is `UntrustedIssuer`. The revocations survive every reset.
         *
         * Call it only while holding [dataDir]'s [DataDirLock]: two hosts over one key store would
         * each write their own revocations over the other's.
         *
         * @throws IllegalStateException if the revocations kept there don't read as a revocation list
         */
        suspend fun open(dataDir: Path, reset: KeyReset, clock: () -> Instant): HostIdentity = withContext(Dispatchers.IO) {
            if (reset == KeyReset.ForgetDevices) setAside(dataDir.resolve(KEY_APP_ID), clock())
            HostIdentity(
                DeviceKeyStore.platform(KEY_APP_ID, dataDir),
                // The store makes the directory itself, and syncs its parent: made here first, it wouldn't.
                RevocationList.open(FileChannelDurableStore(dataDir.resolve(REVOCATIONS_DIR).toFile())),
            )
        }

        /** Renames [keyDir] to `identity.forgotten-<now>` beside it, if there is one to move. */
        private fun setAside(keyDir: Path, now: Instant) {
            if (!Files.exists(keyDir)) return
            val aside = keyDir.resolveSibling("${keyDir.fileName}$FORGOTTEN_SUFFIX${now.toEpochMilliseconds()}")
            Files.move(keyDir, aside, StandardCopyOption.ATOMIC_MOVE)
            log.info { "Forgot the host's key: every pass it signed no longer admits. The old key is kept in $aside." }
        }
    }
}
