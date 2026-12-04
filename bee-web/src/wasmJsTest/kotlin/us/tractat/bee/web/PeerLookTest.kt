package us.tractat.bee.web

import us.tractat.bee.core.PeerIdentity
import us.tractat.kuilt.test.assertAll
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** How the page names a peer: the 🤖 an agent carries, and the colour each peer keeps. */
class PeerLookTest {
    @Test
    fun anAgentReadsWithTheBotFaceAndAPersonOrTheHostWithout() = assertAll(
        { assertEquals("🤖 iain", PeerLook.label(PeerIdentity.agent("iain", Random(1)), emptySet())) },
        { assertEquals("iain", PeerLook.label(PeerIdentity.human("iain"), setOf("iain"))) },
        { assertEquals("bee-host", PeerLook.label(PeerIdentity.host("bee-host"), emptySet())) },
    )

    /** Two agents named iain (a person's Claude and Codex, say) read apart; one alone, or beside the person iain, doesn't need to. */
    @Test
    fun onlyAgentsThatShareANameShowTheirInstance() {
        val claude = PeerIdentity.agent("iain", Random(1))
        val codex = PeerIdentity.agent("iain", Random(2))
        val alike = PeerLook.alike(listOf(claude, codex, PeerIdentity.agent("alex", Random(3))))

        assertAll(
            { assertEquals(setOf("iain"), alike) },
            { assertEquals("🤖 iain #${claude.instance.take(4)}", PeerLook.label(claude, alike)) },
            { assertNotEquals(PeerLook.label(claude, alike), PeerLook.label(codex, alike)) },
            { assertEquals("🤖 alex", PeerLook.label(PeerIdentity.agent("alex", Random(3)), alike), "an agent alone in its name") },
            { assertEquals(emptySet(), PeerLook.alike(listOf(claude, claude)), "one identity shown twice is one agent") },
            { assertEquals(emptySet(), PeerLook.alike(listOf(claude, PeerIdentity.human("iain"))), "the 🤖 already tells an agent from its person") },
        )
    }

    /** The same name and kind, on any page, after any reload or `/clear`, is the same colour. */
    @Test
    fun aPeersColourComesFromItsNameAndKindAlone() = assertAll(
        { assertEquals(PeerLook.hue(PeerIdentity.human("alex")), PeerLook.hue(PeerIdentity.human("alex"))) },
        {
            assertEquals(
                PeerLook.hue(PeerIdentity.agent("alex", Random(1))),
                PeerLook.hue(PeerIdentity.agent("alex", Random(2))),
                "a fresh instance keeps its colour",
            )
        },
        // Pinned, so bee-notions' peer-look.js, which must compute the same, has values to match.
        { assertEquals(6, PeerLook.hue(PeerIdentity.human("iain"))) },
        { assertEquals(2, PeerLook.hue(PeerIdentity.agent("iain", Random(1)))) },
        { assertEquals(3, PeerLook.hue(PeerIdentity.human("alex"))) },
        { assertNull(PeerLook.hue(PeerIdentity.host("bee-host")), "the host is drawn uncoloured") },
    )

    @Test
    fun aPersonAndTheirAgentNeverShareAColour() = assertAll(
        *NAMES.map { name ->
            { assertNotEquals(PeerLook.hue(PeerIdentity.human(name)), PeerLook.hue(PeerIdentity.agent(name, Random(1))), name) }
        }.toTypedArray(),
    )

    /**
     * Names spread over the whole palette, so a handful of people mostly read apart. Mostly: a
     * colour from the name alone is the same on every page, but two names can share one.
     */
    @Test
    fun namesSpreadOverEveryColour() = assertAll(
        { assertEquals((0 until PeerLook.HUES).toSet(), (0 until 32).map { PeerLook.hue(PeerIdentity.human("peer-$it")) }.toSet(), "every slot is some name's") },
        { assertEquals(listOf(6, 3), listOf("iain", "alex").map { PeerLook.hue(PeerIdentity.human(it)) }, "the demo's two people read apart") },
    )

    private companion object {
        val NAMES = listOf("iain", "alex", "sam", "kim", "bea", "room-d", "scout", "ada", "lee", "jo", "max", "pat", "ravi", "noor", "tom", "eve")
    }
}
