package us.tractat.bee.mcp

import us.tractat.bee.core.DEVICE_APP_ID
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.platform
import java.nio.file.Path

/**
 * This machine's own device key, the one a stdio bridge and the companion prove on every claims
 * link: one key per user on a machine, shared by every bridge and companion they run, in
 * `~/.bee/device`. Never under `~/.bee/host`, which is the host's and moves with its `--data-dir`
 * (`docs/architecture/access.md` § Device keys and passes).
 */
object MachineDevice {
    /** `<home>/.bee/device`, where kuilt keeps this machine's key and the passes it was given. */
    fun directory(home: Path): Path = home.resolve(".bee").resolve("device")

    /** This machine's key store under [home]: the same key on every open, in every process. */
    fun keys(home: Path): DeviceKeyStore = DeviceKeyStore.platform(DEVICE_APP_ID, directory(home))

    /** The user's home, `user.home`. */
    fun home(): Path = Path.of(System.getProperty("user.home"))
}
