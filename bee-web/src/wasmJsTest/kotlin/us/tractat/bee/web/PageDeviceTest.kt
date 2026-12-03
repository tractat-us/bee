package us.tractat.bee.web

import kotlinx.coroutines.test.runTest
import us.tractat.bee.core.DEVICE_APP_ID
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.platform
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A page's claims dial with its origin's own key, the one in IndexedDB, and a page with no secure
 * context opens none (bee#291, bee#282). Karma's page is on `localhost`, a secure context.
 */
class PageDeviceTest {
    /** A store of its own over the origin's database is what the next load of the page opens. */
    @Test
    fun aPageDialsWithItsOriginsKeyTheSameAfterAReload() = runTest {
        val dialled = assertNotNull(pageClaims(secureContext = true) { keys -> keys })
        val kept = DeviceKeyStore.platform(DEVICE_APP_ID).deviceKey().id
        val proved = dialled.deviceKey().id
        assertAll(
            { assertTrue(isSecureContext(), "rig: Karma's page is a secure context") },
            { assertEquals(kept, proved, "the page dials with the key its origin keeps") },
        )
    }

    @Test
    fun aPageWithNoSecureContextOpensNoClaimsLink() {
        var opened = 0
        val claims = pageClaims(secureContext = false) { keys -> keys.also { opened++ } }
        assertAll(
            { assertNull(claims) },
            { assertEquals(0, opened, "nothing is opened, so nothing is rebuilt") },
        )
    }
}
