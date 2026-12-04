package us.tractat.bee.web

import kotlinx.serialization.json.Json
import us.tractat.bee.core.InviteLinks
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

/** What Join's "A phone or laptop" choice shows, by how the host answered `GET /invite`. */
class PhoneChoiceTest {
    private val minted = InviteSource.Minted { }

    private fun choice(status: Int, text: String?) = PhoneChoice.of(status, text) { minted }

    private fun json(links: InviteLinks) = Json.encodeToString(InviteLinks.serializer(), links)

    @Test
    fun aLanHostOnItsOwnMachineGivesItsLinkToScan() {
        val links = InviteLinks(numeric = listOf("http://192.168.1.20:8233/?k=abc"), named = "http://bee.local:8233/?k=abc")
        val source = assertIs<PhoneChoice.Scan>(choice(200, json(links))).source
        assertEquals(links, assertIs<InviteSource.Fixed>(source).links)
    }

    @Test
    fun aHostedBoardMintsItsLink() {
        val links = InviteLinks(numeric = emptyList(), named = "https://bee.tractat.us/", joins = InviteLinks.Joins.Anywhere)
        assertSame(minted, assertIs<PhoneChoice.Scan>(choice(200, json(links))).source)
    }

    /** `bee-up --local`, or `bee-host` without `--lan`: the host answers 404, and the pane says how to restart it. */
    @Test
    fun aLoopbackHostSaysHowToReachAPhone() {
        val why = assertIs<PhoneChoice.Unreachable>(choice(404, "This host is on this machine alone.")).plain
        assertAll(
            { assertEquals(PhoneChoice.LOOPBACK, choice(404, null)) },
            { assertContains(why, "bee-up (without --local)") },
            { assertContains(why, "bee-host --lan") },
        )
    }

    @Test
    fun aLanHostAskedFromElsewhereSendsThePhoneToTheBoardsComputer() {
        assertEquals(PhoneChoice.ELSEWHERE, choice(403, """{"refused":"not-the-owners-page","why":"Only the board's owner…"}"""))
    }

    /** A hosted board that forgot this tab's key (#325): the way back is to pair again, not the board's own computer. */
    @Test
    fun aHostedBoardThatNoLongerAdmitsTheTabSaysToPairAgain() {
        val choice = choice(403, """{"refused":"not-admitted","why":"Only someone already on the board may ask for its link."}""")
        assertAll(
            { assertEquals(PhoneChoice.NOT_ADMITTED, choice) },
            { assertContains(assertIs<PhoneChoice.Unreachable>(choice).plain, "Pair this screen again") },
        )
    }

    /** An older host, or a proxy's own 403, says nothing the page can read: it reads as it did before refusals said why. */
    @Test
    fun aRefusalThatDoesNotSayWhyReadsAsBefore() {
        assertAll(
            { assertEquals(PhoneChoice.ELSEWHERE, choice(403, "Only the board's owner, on the host's own machine, may ask for its join link.")) },
            { assertEquals(PhoneChoice.ELSEWHERE, choice(403, null)) },
            { assertEquals(PhoneChoice.ELSEWHERE, choice(403, """{"refused":"a-reason-from-a-newer-host","why":"…"}""")) },
            { assertEquals(PhoneChoice.ELSEWHERE, choice(403, "<html>Forbidden</html>")) },
        )
    }

    @Test
    fun noAnswerOrAProxysPageSaysToReload() {
        assertAll(
            { assertEquals(PhoneChoice.UNANSWERED, choice(0, null)) },
            { assertEquals(PhoneChoice.UNANSWERED, choice(200, "<html>a proxy's page</html>")) },
            { assertEquals(PhoneChoice.UNANSWERED, choice(502, "Bad gateway")) },
        )
    }
}
