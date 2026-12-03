package us.tractat.bee.core

/**
 * The app id every bee device keeps its own key under, through kuilt's `DeviceKeyStore.platform`: a
 * page's in its origin's IndexedDB, a machine's under `~/.bee/device`. Each claims link proves that
 * key (`docs/architecture/access.md` § Device keys and passes). The host keeps its own key apart,
 * under its data dir.
 */
const val DEVICE_APP_ID: String = "bee"
