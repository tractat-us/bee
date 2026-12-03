package us.tractat.bee.mcp

import us.tractat.bee.core.DEVICE_APP_ID
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.platform
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/**
 * This machine's own device key, the one a stdio bridge and the companion prove on every claims
 * link: one key per user on a machine, shared on purpose by every bridge and companion they run,
 * in `~/.bee/device`. Never under `~/.bee/host`, which is the host's and moves with its `--data-dir`
 * (`docs/architecture/access.md` § Device keys and passes). `$BEE_DEVICE_DIR` moves it, so a test
 * or a scratch setup keeps its own.
 */
object MachineDevice {
    /** The variable that moves this machine's key out of `~/.bee/device`. */
    const val DIR_VARIABLE: String = "BEE_DEVICE_DIR"

    private val OWNER_ONLY = PosixFilePermissions.fromString("rwx------")

    /** `$BEE_DEVICE_DIR` from [environment], else `<home>/.bee/device`. */
    fun directory(environment: (String) -> String?, home: Path): Path =
        environment(DIR_VARIABLE)?.takeIf { it.isNotBlank() }?.let(Path::of) ?: home.resolve(".bee").resolve("device")

    /** This process's: `$BEE_DEVICE_DIR`, else `~/.bee/device` under `user.home`. */
    fun directory(): Path = directory(System::getenv, Path.of(System.getProperty("user.home")))

    /**
     * This machine's key store in [directory]: the same key on every open, in every process. The
     * directory, and the one kuilt keeps the key in beneath it, are made owner-only first, even if
     * they existed with looser bits: kuilt makes its own directory, and the passes in it, readable by all.
     */
    fun keys(directory: Path): DeviceKeyStore {
        listOf(directory, directory.resolve(DEVICE_APP_ID)).forEach { dir ->
            Files.createDirectories(dir)
            Files.setPosixFilePermissions(dir, OWNER_ONLY)
        }
        return DeviceKeyStore.platform(DEVICE_APP_ID, directory)
    }
}
