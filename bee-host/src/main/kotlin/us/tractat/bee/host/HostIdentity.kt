package us.tractat.bee.host

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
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
 * pass the host issued `UntrustedIssuer`, which is safe. Losing [revocations] alone lets a revoked
 * device back on its old pass. `--forget-devices` ([KeyReset.ForgetDevices]) loses both, the key
 * first: every old pass is void already, so the list guards nothing, and the forget is a clean
 * slate (Iain, 2026-12-02, bee#308).
 *
 * [personas] is what kuilt's gate and claims room read about a joiner's persona. bee's own devices
 * act as `ActAs.Device` and name none, so it stays empty; it lives in memory until bee adopts
 * personas (bee#302), which decides whether it is kept across restarts like [revocations].
 */
class HostIdentity internal constructor(
    /** The host's own key: made on the first call that needs it, the same across restarts. */
    val keys: DeviceKeyStore,
    /** Every device revoked on this host, kept across restarts. */
    val revocations: RevocationList,
    /** The persona graphs the gate and the claims room share, in [keys]' scheme; in memory, see above. */
    val personas: PersonaCache = PersonaCache.inMemory(PERSONA_BOUND, keys.keyScheme),
) {
    companion object {
        /** How many personas [personas] keeps beyond the ones it never evicts: kuilt's own example's bound. */
        const val PERSONA_BOUND: Int = 500

        /** The host's key, as kuilt's platform store keeps it: `<dataDir>/identity/`. */
        const val KEY_APP_ID: String = "identity"

        /** The revocation list's store: `<dataDir>/revocations/`. */
        const val REVOCATIONS_DIR: String = "revocations"

        /**
         * Where [KeyReset.ForgetDevices] moves what it forgets, beside it: `identity.forgotten-<epoch ms>`
         * and `revocations.forgotten-<epoch ms>`, at the same time.
         */
        internal const val FORGOTTEN_SUFFIX: String = ".forgotten-"

        /**
         * The identity [dataDir] keeps, after [reset]. [KeyReset.ForgetDevices] first moves the key's
         * directory aside, never deleting it, so the host makes a new key and every pass it issued
         * before is `UntrustedIssuer`. Then it moves the revocations aside the same way, so a device
         * revoked before the forget pairs again after it like any other. Every other reset keeps both.
         *
         * Call it only while holding [dataDir]'s [DataDirLock]: two hosts over one key store would
         * each write their own revocations over the other's.
         *
         * @throws IllegalStateException if the revocations kept there don't read as a revocation list
         */
        suspend fun open(dataDir: Path, reset: KeyReset, clock: () -> Instant): HostIdentity = withContext(Dispatchers.IO) {
            if (reset == KeyReset.ForgetDevices) {
                val now = clock()
                // The key goes first. Stopped between the two, the host keeps its revocations over a
                // new key, which is safe; the other way round it would keep the old key, list-less.
                setAside(dataDir.resolve(KEY_APP_ID), now, "every pass the host's key signed no longer admits.")
                setAside(dataDir.resolve(REVOCATIONS_DIR), now, "a device revoked before pairs again like any other.")
            }
            HostIdentity(
                DeviceKeyStore.platform(KEY_APP_ID, dataDir),
                // The store makes the directory itself, and syncs its parent: made here first, it wouldn't.
                RevocationList.open(FileChannelDurableStore(dataDir.resolve(REVOCATIONS_DIR).toFile())),
            )
        }

        /** Renames [dir] to `<name>.forgotten-<now>` beside it, if there is one to move, and logs what that [means]. */
        private fun setAside(dir: Path, now: Instant, means: String) {
            if (!Files.exists(dir)) return
            val aside = dir.resolveSibling("${dir.fileName}$FORGOTTEN_SUFFIX${now.toEpochMilliseconds()}")
            Files.move(dir, aside, StandardCopyOption.ATOMIC_MOVE)
            log.info { "Forgot ${dir.fileName}/: $means The old one is kept in $aside." }
        }
    }
}
