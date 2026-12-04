package us.tractat.bee.host

import kotlinx.coroutines.test.runTest
import us.tractat.kuilt.identity.DeviceKey
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.identity.GrantScope
import us.tractat.kuilt.identity.GrantTrust
import us.tractat.kuilt.identity.GrantVerdict
import us.tractat.kuilt.test.assertAll
import java.nio.file.Files
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Instant

/**
 * The host's own key and its revocations on disk (bee#290), each boot a [HostIdentity.open] on the
 * same data dir: what a restart, and a restart with `--forget-devices`, does to the passes it signed.
 * [ClaimsPassTest] proves the claims room signs with this key and checks against this list.
 */
class HostIdentityTest {
    private val dir = Files.createTempDirectory("w290-host-identity-")

    @AfterTest
    fun clean() {
        dir.toFile().deleteRecursively()
    }

    private suspend fun boot(reset: KeyReset = KeyReset.Keep) = HostIdentity.open(dir, reset) { BOOTED }

    /** The check the claims room makes of a pass shown to it: built, as the room builds it, from the host's key and list. */
    private suspend fun HostIdentity.trust() = GrantTrust(keys.deviceKey().id, revocations)

    @Test
    fun theHostsKeyIsTheSameAfterARestartAndANewLink() = runTest {
        val first = boot().keys.deviceKey().id
        val restarted = boot().keys.deviceKey().id
        val newLink = boot(KeyReset.NewLink).keys.deviceKey().id
        assertAll(
            { assertEquals(first, restarted, "a plain restart keeps the host's key") },
            { assertEquals(first, newLink, "--new-link keeps the host's key: only the link changes") },
        )
    }

    @Test
    fun aRevocationOutlivesARestartAndANewLink() = runTest {
        val first = boot()
        val device = DeviceKey.generate().id
        val pass = Grant.issue(first.keys.deviceKey(), device, GrantScope.AnyRoomOfIssuer, issuedAt = ISSUED, notAfter = Grant.NO_EXPIRY)
        val before = first.trust().verify(pass, device, ROOM, now = ISSUED)
        first.revocations.revoke(device, notBefore = ISSUED + 1)

        val restarted = boot()
        val after = restarted.trust().verify(pass, device, ROOM, now = ISSUED + 2)
        val newLink = boot(KeyReset.NewLink)
        val afterNewLink = newLink.trust().verify(pass, device, ROOM, now = ISSUED + 2)
        assertAll(
            { assertEquals(GrantVerdict.Valid, before, "rig: the pass admitted before it was revoked") },
            { assertEquals(ISSUED + 1, restarted.revocations.notBefore(device), "the cutoff is read back") },
            { assertEquals(GrantVerdict.Revoked, after, "the restarted host refuses the revoked pass") },
            // --new-link keeps the key, so a list it dropped would let the revoked pass back in.
            { assertEquals(GrantVerdict.Revoked, afterNewLink, "--new-link keeps the revocations") },
        )
    }

    @Test
    fun forgettingDevicesMakesEveryEarlierPassUntrusted() = runTest {
        val first = boot()
        val device = DeviceKey.generate().id
        val pass = Grant.issue(first.keys.deviceKey(), device, GrantScope.AnyRoomOfIssuer, issuedAt = ISSUED, notAfter = Grant.NO_EXPIRY)
        val before = first.trust().verify(pass, device, ROOM, now = ISSUED)

        val forgot = boot(KeyReset.ForgetDevices)
        val after = forgot.trust().verify(pass, device, ROOM, now = ISSUED)
        val newKey = forgot.keys.deviceKey().id
        val nextBoot = boot().keys.deviceKey().id
        val aside = dir.listDirectoryEntries().map { it.name }
        assertAll(
            { assertEquals(GrantVerdict.Valid, before, "rig: the pass admitted before the reset") },
            { assertEquals(GrantVerdict.UntrustedIssuer, after, "a pass signed before --forget-devices") },
            { assertNotEquals(pass.issuer.signer, newKey, "the host made a new key") },
            { assertEquals(newKey, nextBoot, "the new key is the one the next restart keeps") },
            {
                assertEquals(
                    listOf("${HostIdentity.KEY_APP_ID}${HostIdentity.FORGOTTEN_SUFFIX}${BOOTED.toEpochMilliseconds()}"),
                    aside.filter { it.startsWith("${HostIdentity.KEY_APP_ID}${HostIdentity.FORGOTTEN_SUFFIX}") },
                    "the old key is moved aside, not deleted",
                )
            },
        )
    }

    /**
     * A forget is a clean slate (Iain, 2026-12-02, bee#308): a device revoked before it pairs again
     * after it, on a pass the new key signs.
     *
     * A cutoff kept across the forget refuses only a fresh pass dated before it: one issued in the
     * same millisecond, or by a clock set back across the restart. A pass dated later is good either
     * way, so this test dates the new pass inside the old cutoff, where keeping the list refuses it.
     */
    @Test
    fun aDeviceRevokedBeforeForgettingDevicesPairsAgainAfter() = runTest {
        val first = boot()
        val device = DeviceKey.generate().id
        first.revocations.revoke(device, notBefore = ISSUED + 1)
        val old = Grant.issue(first.keys.deviceKey(), device, GrantScope.AnyRoomOfIssuer, issuedAt = ISSUED, notAfter = Grant.NO_EXPIRY)
        val before = first.trust().verify(old, device, ROOM, now = ISSUED)

        val forgot = boot(KeyReset.ForgetDevices)
        val paired = Grant.issue(forgot.keys.deviceKey(), device, GrantScope.AnyRoomOfIssuer, issuedAt = ISSUED, notAfter = Grant.NO_EXPIRY)
        val after = forgot.trust().verify(paired, device, ROOM, now = ISSUED)
        val restarted = boot()
        val afterRestart = restarted.trust().verify(paired, device, ROOM, now = ISSUED)
        val aside = dir.listDirectoryEntries().map { it.name }
        assertAll(
            { assertEquals(GrantVerdict.Revoked, before, "rig: before the forget, a pass dated inside the cutoff is refused") },
            { assertEquals(GrantVerdict.Valid, after, "the device pairs again after --forget-devices") },
            { assertEquals(null, forgot.revocations.notBefore(device), "the forget clears the revocations") },
            { assertEquals(GrantVerdict.Valid, afterRestart, "and the next restart doesn't bring them back") },
            {
                assertEquals(
                    listOf("${HostIdentity.REVOCATIONS_DIR}${HostIdentity.FORGOTTEN_SUFFIX}${BOOTED.toEpochMilliseconds()}"),
                    aside.filter { it.startsWith("${HostIdentity.REVOCATIONS_DIR}${HostIdentity.FORGOTTEN_SUFFIX}") },
                    "the old list is moved aside, not deleted",
                )
            },
        )
    }

    @Test
    fun forgettingDevicesOnAFreshDataDirMakesAKey() = runTest {
        val forgot = boot(KeyReset.ForgetDevices).keys.deviceKey().id
        assertEquals(forgot, boot().keys.deviceKey().id)
    }

    private companion object {
        val BOOTED: Instant = Instant.parse("2026-12-01T12:00:00Z")
        val ISSUED: Long = BOOTED.toEpochMilliseconds()
        const val ROOM = "claims"
    }
}
