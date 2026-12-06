package us.tractat.bee.host

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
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
 * [personas] is what kuilt's gate and claims room read about a joiner's persona (bee#302). It is
 * kept across restarts like [revocations], and for the same reason: a persona's graph carries the
 * revocations and retirements its person made, so a host that lost it would let a revoked key back
 * in. A store that doesn't read as a persona cache stops the boot rather than open empty. A forget
 * sets it aside with the rest.
 */
class HostIdentity internal constructor(
    /** The host's own key: made on the first call that needs it, the same across restarts. */
    val keys: DeviceKeyStore,
    /** Every device revoked on this host, kept across restarts. */
    val revocations: RevocationList,
    /** The persona graphs the gate and the claims room share, checked in P-256 as [keys] signs, kept across restarts. */
    val personas: PersonaCache,
) {
    companion object {
        /** How many personas [personas] keeps beyond the ones it never evicts: kuilt's own example's bound. */
        const val PERSONA_BOUND: Int = 500

        /** The host's key, as kuilt's platform store keeps it: `<dataDir>/identity/`. */
        const val KEY_APP_ID: String = "identity"

        /** The revocation list's store: `<dataDir>/revocations/`. */
        const val REVOCATIONS_DIR: String = "revocations"

        /** The persona cache's store: `<dataDir>/personas/`. */
        const val PERSONAS_DIR: String = "personas"

        /**
         * Where [KeyReset.ForgetDevices] moves what it forgets, beside it: `identity.forgotten-<epoch ms>`,
         * `revocations.forgotten-<epoch ms>` and `personas.forgotten-<epoch ms>`, at the same time.
         */
        internal const val FORGOTTEN_SUFFIX: String = ".forgotten-"

        /**
         * The identity [dataDir] keeps, after [reset]. [KeyReset.ForgetDevices] first moves the key's
         * directory aside, never deleting it, so the host makes a new key and every pass it issued
         * before is `UntrustedIssuer`. Then it moves the revocations aside the same way, so a device
         * revoked before the forget pairs again after it like any other, and the persona graphs last,
         * since a forget is a clean slate (bee#308). Every other reset keeps all three.
         *
         * Call it only while holding [dataDir]'s [DataDirLock]: two hosts over one key store would
         * each write their own revocations over the other's.
         *
         * @throws IllegalStateException if the revocations kept there don't read as a revocation list,
         *   or the personas don't read as a persona cache, naming `<dataDir>/personas/`
         */
        suspend fun open(dataDir: Path, reset: KeyReset, clock: () -> Instant): HostIdentity = withContext(Dispatchers.IO) {
            if (reset == KeyReset.ForgetDevices) {
                val now = clock()
                // The key goes first. Stopped between the two, the host keeps its revocations over a
                // new key, which is safe; the other way round it would keep the old key, list-less.
                setAside(dataDir.resolve(KEY_APP_ID), now, "every pass the host's key signed no longer admits.")
                setAside(dataDir.resolve(REVOCATIONS_DIR), now, "a device revoked before pairs again like any other.")
                setAside(dataDir.resolve(PERSONAS_DIR), now, "a persona heard before is a stranger until it joins again.")
            }
            HostIdentity(
                DeviceKeyStore.platform(KEY_APP_ID, dataDir),
                // The stores make their directories themselves, and sync the parent: made here first, they wouldn't.
                RevocationList.open(FileChannelDurableStore(dataDir.resolve(REVOCATIONS_DIR).toFile())),
                openPersonas(dataDir.resolve(PERSONAS_DIR)),
            )
        }

        /** The persona cache kept in [dir], or a boot stopped by a message naming [dir] when it is damaged. */
        private suspend fun openPersonas(dir: Path): PersonaCache = try {
            PersonaCache.open(FileChannelDurableStore(dir.toFile()), PERSONA_BOUND)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            throw IllegalStateException("$dir/ doesn't read as the host's persona cache, so the host won't start: ${e.message}", e)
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
