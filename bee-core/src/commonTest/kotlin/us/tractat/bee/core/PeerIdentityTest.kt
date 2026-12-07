package us.tractat.bee.core

import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.test.assertAll
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeerIdentityTest {
    @Test
    fun formatsAndParsesBothKinds() {
        val minted = PeerIdentity.agent("bee", Random(42))
        assertAll(
            { assertEquals("agent:bee#0a1b2c3d", PeerIdentity.parse("agent:bee#0a1b2c3d").toString()) },
            { assertEquals(PeerIdentity(PeerKind.Agent, "bee", "0a1b2c3d"), PeerIdentity.parse("agent:bee#0a1b2c3d")) },
            { assertEquals("human:iain", PeerIdentity.parse("human:iain").toString()) },
            { assertEquals(PeerIdentity.human("iain"), PeerIdentity.parse("human:iain")) },
            { assertTrue(Regex("[0-9a-f]{8}").matches(minted.instance), "instance was ${minted.instance}") },
            { assertEquals(minted, PeerIdentity.parse(minted.toString())) },
        )
    }

    /** The host is `host:<name>`, its own kind with no instance (bee#71). */
    @Test
    fun formatsAndParsesTheHost() {
        assertAll(
            { assertEquals("host:bee-host", PeerIdentity.host("bee-host").toString()) },
            { assertEquals(PeerIdentity(PeerKind.Host, "bee-host", ""), PeerIdentity.parse("host:bee-host")) },
            { assertFailsWith<IllegalArgumentException> { PeerIdentity(PeerKind.Host, "bee-host", "00000000") } },
        )
    }

    /** A snapshot from before the host had its kind names it `agent:bee-host#00000000`; it still reads as the host. */
    @Test
    fun oldEncodedHostDecodesAsTheHost() {
        assertAll(
            { assertEquals(PeerIdentity.host("bee-host"), PeerIdentity.parse("agent:bee-host#00000000")) },
            { assertEquals(PeerKind.Agent, PeerIdentity.parse("agent:bee-host#00000001").kind, "only that one identity is the old host") },
            { assertEquals(PeerKind.Agent, PeerIdentity.parse("agent:bee#00000000").kind, "and only under its name") },
        )
    }

    @Test
    fun parseRefusesWhatItCannotRead() {
        assertAll(
            { assertFailsWith<IllegalArgumentException> { PeerIdentity.parse("robot:x") } },
            { assertFailsWith<IllegalArgumentException> { PeerIdentity.parse("agent:bee") } },
            { assertFailsWith<IllegalArgumentException> { PeerIdentity.parse("human:") } },
            { assertFailsWith<IllegalArgumentException> { PeerIdentity.parse("host:") } },
        )
    }

    @Test
    fun aHumanWithAPersonRoundTrips() {
        val iain = PeerIdentity.human("Iain", P1)
        assertAll(
            { assertEquals("human:Iain@${P1.value}", iain.toString()) },
            { assertEquals(iain, PeerIdentity.parse(iain.toString())) },
        )
    }

    @Test
    fun anAgentWithAPersonRoundTrips() {
        val claude = PeerIdentity(PeerKind.Agent, "Claude", "1a2b3c4d", P1)
        assertAll(
            { assertEquals("agent:Claude#1a2b3c4d@${P1.value}", claude.toString()) },
            { assertEquals(claude, PeerIdentity.parse(claude.toString())) },
        )
    }

    /** Records, surfaces and orphan options written before personas read back person-less (Review Focus 1). */
    @Test
    fun anIdentityFromBeforePersonasReadsPersonLess() {
        assertAll(
            { assertNull(PeerIdentity.parse("human:Iain").person) },
            { assertNull(PeerIdentity.parse("agent:Claude#1a2b3c4d").person) },
            { assertEquals(PeerIdentity.human("Iain"), PeerIdentity.parse("human:Iain")) },
        )
    }

    @Test
    fun aNameWithAnAtSignKeepsIt() {
        val withPerson = PeerIdentity.parse(PeerIdentity.human("a@b", P1).toString())
        assertAll(
            { assertEquals("a@b", withPerson.name) },
            { assertEquals(P1, withPerson.person) },
            { assertEquals(PeerIdentity.human("a@b"), PeerIdentity.parse("human:a@b"), "a name's own @ is no person") },
            { assertEquals(PeerIdentity.human("a@persona", P1), PeerIdentity.parse("human:a@persona@${P1.value}")) },
        )
    }

    @Test
    fun twoIainsAreTwoPeople() {
        assertNotEquals(PeerIdentity.human("Iain", P1), PeerIdentity.human("Iain", P2))
    }

    @Test
    fun aHostHasNoPerson() {
        assertAll(
            { assertFailsWith<IllegalArgumentException> { PeerIdentity(PeerKind.Host, "bee-host", "", P1) } },
            { assertFailsWith<IllegalArgumentException> { PeerIdentity.parse("host:bee-host@${P1.value}") } },
        )
    }

    @Test
    fun anUnparseablePersonIsRefused() {
        assertFailsWith<IllegalArgumentException> { PeerIdentity.parse("human:Iain@persona:nonsense") }
    }

    private companion object {
        /** Two well-formed persona names: `persona:z` and the base58btc of 32 bytes of 0x01, and of 0x02. */
        val P1: PersonaId = PersonaId.parse("persona:z4vJ9JU1bJJE96FWSJKvHsmmFADCg4gpZQff4P3bkLKi")!!
        val P2: PersonaId = PersonaId.parse("persona:z8qbHbw2BbbTHBW1sbeqakYXVKRQM8Ne7pLK7m6CVfeR")!!
    }
}
