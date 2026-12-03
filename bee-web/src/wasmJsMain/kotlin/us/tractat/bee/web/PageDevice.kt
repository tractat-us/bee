package us.tractat.bee.web

import us.tractat.bee.core.ClaimsConnection
import us.tractat.bee.core.DEVICE_APP_ID
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.platform

/**
 * This page's claims, opened by [open] on the origin's own device key, `DeviceKeyStore.platform("bee")`:
 * a WebCrypto key the page can't export, kept in IndexedDB, so every tab and every reload of the
 * origin is one device, and each claims link proves that key.
 *
 * Null, and [open] never called, in a page with no secure context: a LAN page over plain `http:`
 * has no WebCrypto, so it can hold no key and opens no claims link, rather than rebuild one that
 * can't open ([#282](https://github.com/tractat-us/bee/issues/282)).
 */
internal fun pageClaims(secureContext: Boolean, open: (DeviceKeyStore) -> ClaimsConnection): ClaimsConnection? =
    if (secureContext) open(DeviceKeyStore.platform(DEVICE_APP_ID)) else null

/** Whether this page runs in a secure context (`https:` or loopback), where WebCrypto exists. */
internal fun isSecureContext(): Boolean = js("window.isSecureContext === true")
