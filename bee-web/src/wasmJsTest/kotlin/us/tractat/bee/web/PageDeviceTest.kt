package us.tractat.bee.web

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import us.tractat.bee.core.DEVICE_APP_ID
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.platform
import us.tractat.kuilt.test.assertAll
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * A page acts as one persona, kept in its origin's IndexedDB, and a page with no secure context acts
 * as none (bee#302, bee#282). Karma's page is on `localhost`, a secure context; its databases
 * outlive one test, so every test here finds the persona the first one minted.
 */
class PageDeviceTest {
    @Test
    fun thePageMintsOnePersonaAndKeepsIt() = runTest {
        val first = assertNotNull(pagePersona(secureContext = true))
        val again = assertNotNull(pagePersona(secureContext = true))
        assertAll(
            { assertTrue(isSecureContext(), "rig: Karma's page is a secure context") },
            { assertEquals(first.persona.id, again.persona.id, "a second open finds the persona the first one kept") },
            { assertEquals(listOf(first.persona.id), again.store.personas().map { it.id }, "and mints no other") },
        )
    }

    /**
     * Review Focus 2: two tabs opened at once on a fresh browser act as one persona, not two
     * strangers. A database no other test has written stands for the fresh browser.
     *
     * The interleaving is forced. This test is the first tab: it takes the lock, lets the page's own
     * open start as the second tab, waits a second of real time, and only then mints. The second
     * must still be waiting then, and afterwards find the first tab's persona. Without the lock, it
     * opens the empty store at once and mints a stranger within that second.
     */
    @Test
    fun twoOpensAtOnceShareOnePersona() = runTest {
        val fresh = "bee-personas-fresh-${Random.nextLong().toULong()}"
        val firstHolds = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Deferred<PagePersona?>>()
        val firstTab = async {
            withWebLock(PERSONA_LOCK) {
                firstHolds.complete(Unit)
                val second = secondStarted.await()
                withContext(Dispatchers.Default) { delay(1.seconds) }
                val secondWaited = !second.isCompleted
                openPersonaStore(DeviceKeyStore.platform(DEVICE_APP_ID), fresh).mint(Random(302)).id to secondWaited
            }
        }
        firstHolds.await()
        val secondTab = async { pagePersona(secureContext = true, fresh) }
        secondStarted.complete(secondTab)
        val (minted, secondWaited) = firstTab.await()
        val second = assertNotNull(secondTab.await())
        assertAll(
            { assertTrue(secondWaited, "the second tab waits while the first holds the lock") },
            { assertEquals(minted, second.persona.id, "and then acts as the first tab's persona") },
            { assertEquals(listOf(minted), second.store.personas().map { it.id }, "minting no other") },
        )
    }

    @Test
    fun aPageWithNoSecureContextHasNoPersona() = runTest {
        assertNull(pagePersona(secureContext = false))
    }
}
