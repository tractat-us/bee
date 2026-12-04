package us.tractat.bee.web

import kotlinx.browser.document
import us.tractat.bee.core.MintedInvite
import us.tractat.kuilt.test.assertAll
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * A hosted board's phone pane mints its link each time it is shown, so two asks can be in flight
 * at once, and their answers can arrive in either order. The source here holds each ask's callback
 * until the test answers it, which forces the order.
 */
class InvitePaneTest {
    private val container = document.createElement("div").also { document.body?.appendChild(it) }
    private val asks = mutableListOf<(Result<MintedInvite>) -> Unit>()
    private val pane = InvitePane(container).also { it.answer(PhoneChoice.Scan(InviteSource.Minted { done -> asks += done })) }

    @AfterTest
    fun detach() {
        container.remove()
    }

    private fun link(): String? = container.querySelector("#invite-link")?.textContent

    private fun coded(): String? = container.querySelector("#invite-qr")?.getAttribute("data-text")

    private fun minted(link: String) = Result.success(MintedInvite(link, Instant.fromEpochSeconds(0)))

    /** An earlier ask that fails after a later one succeeded must not clear the good link. */
    @Test
    fun aStaleFailureLeavesTheFreshLink() {
        pane.shown()
        pane.shown()
        asks[1](minted(FRESH))
        asks[0](Result.failure(IllegalStateException("Couldn't make a link.")))
        assertAll(
            { assertEquals(FRESH, link()) },
            { assertEquals(FRESH, coded()) },
        )
    }

    /** An earlier ask that succeeds after a later one must not put its older link back on show. */
    @Test
    fun aStaleLinkIsNotShown() {
        pane.shown()
        pane.shown()
        asks[1](minted(FRESH))
        asks[0](minted(STALE))
        assertAll(
            { assertEquals(FRESH, link()) },
            { assertEquals(FRESH, coded()) },
        )
    }

    /** Reopened, the pane shows no link until the host answers the new ask: the old one may have stopped working. */
    @Test
    fun reopeningAsksAgainBeforeShowingALink() {
        pane.shown()
        asks[0](minted(STALE))
        pane.hidden()
        pane.shown()
        assertAll(
            { assertEquals(ASKING, link()) },
            { assertEquals(null, coded()) },
        )
    }

    private companion object {
        const val FRESH = "https://bee.example/#i=fresh"
        const val STALE = "https://bee.example/#i=stale"
        const val ASKING = "Asking the board for a join link…"
    }
}
