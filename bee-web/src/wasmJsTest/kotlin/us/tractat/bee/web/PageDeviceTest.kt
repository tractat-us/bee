package us.tractat.bee.web

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import us.tractat.kuilt.test.assertAll
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
     */
    @Test
    fun twoOpensAtOnceShareOnePersona() = runTest {
        val fresh = "bee-personas-fresh-${Random.nextLong().toULong()}"
        val one = async { pagePersona(secureContext = true, fresh) }
        val other = async { pagePersona(secureContext = true, fresh) }
        val ids = listOf(one.await(), other.await()).map { assertNotNull(it).persona.id }
        val kept = assertNotNull(pagePersona(secureContext = true, fresh)).store.personas()
        assertAll(
            { assertEquals(ids.first(), ids.last(), "both opens act as one persona") },
            { assertEquals(1, kept.size, "the store holds one persona: $kept") },
        )
    }

    @Test
    fun aPageWithNoSecureContextHasNoPersona() = runTest {
        assertNull(pagePersona(secureContext = false))
    }
}
