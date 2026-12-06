package us.tractat.bee.core

import us.tractat.kuilt.identity.PersonaId
import kotlin.random.Random

/**
 * Whether a peer is a person, a coding agent, or the host.
 *
 * A kind is self-declared, so no new gate may rest on it (spec §5.7, bee#68). [Host] is a label
 * only: what the host opens its own surfaces as, so the board shows them as the host's (bee#71).
 */
enum class PeerKind { Human, Agent, Host }

/**
 * Who a peer is, above any connection or CRDT author.
 *
 * Agents are `agent:<name>#<instance>`, with a fresh 8-hex [instance] per bridge identity.
 * Humans are `human:<name>`, and have no instance.
 * The host is `host:<name>`, with no instance either.
 *
 * A human or an agent may name its [person], a kuilt persona (bee#302), and its wire form then ends
 * `@<persona id>`: `human:Iain@persona:z…`, `agent:Claude#1a2b3c4d@persona:z…`. A page names its
 * own persona; an identity written before personas, or by a peer that holds none, names no person.
 * Equality is the whole identity's, so two people who both type "Iain" are two identities; a rule
 * that keys on the person reads [person]. The host is no person.
 *
 * The person is declared by whoever wrote the identity, like the rest of it: nothing attests it
 * yet (tractat-us/kuilt#3149).
 */
data class PeerIdentity(val kind: PeerKind, val name: String, val instance: String, val person: PersonaId? = null) {
    init {
        require(name.isNotEmpty()) { "A peer name is empty." }
        require(':' !in name && '#' !in name) { "A peer name holds ':' or '#': $name" }
        when (kind) {
            PeerKind.Agent -> require(INSTANCE.matches(instance)) { "An agent instance is not 8 lowercase hex: $instance" }
            PeerKind.Human -> require(instance.isEmpty()) { "A human identity has an instance: $instance" }
            PeerKind.Host -> {
                require(instance.isEmpty()) { "A host identity has an instance: $instance" }
                require(person == null) { "A host identity names a person: ${person?.value}" }
            }
        }
    }

    override fun toString(): String {
        val peer = when (kind) {
            PeerKind.Agent -> "agent:$name#$instance"
            PeerKind.Human -> "human:$name"
            PeerKind.Host -> "host:$name"
        }
        return if (person == null) peer else "$peer$PERSON_SEPARATOR${person.value}"
    }

    companion object {
        private val INSTANCE = Regex("[0-9a-f]{8}")
        private val AGENT = Regex("agent:([^:#]+)#([0-9a-f]{8})")
        private val HUMAN = Regex("human:([^:#]+)")
        private val HOST = Regex("host:([^:#]+)")

        /**
         * How bee wrote the host before it had its own kind: an agent named for it. Snapshots from
         * then still hold it, as who opened a surface, so it reads as the host.
         */
        private const val OLD_HOST = "agent:bee-host#00000000"

        /** What comes between a peer and its person on the wire. A name may hold it too, so [parse] reads from the right. */
        private const val PERSON_SEPARATOR = '@'

        /** How every persona id starts. A name holds no `:`, so a suffix starting with this is always a person. */
        private const val PERSONA_PREFIX = "persona:"

        /** A fresh agent identity named [name], its instance drawn from [random]. */
        fun agent(name: String, random: Random): PeerIdentity =
            PeerIdentity(PeerKind.Agent, name, random.nextInt().toUInt().toString(16).padStart(8, '0'))

        /** A person named [name], acting as [person], or as none for a peer that holds no persona. */
        fun human(name: String, person: PersonaId? = null): PeerIdentity = PeerIdentity(PeerKind.Human, name, "", person)

        fun host(name: String): PeerIdentity = PeerIdentity(PeerKind.Host, name, "")

        /**
         * Reads the form [toString] writes, with or without a person, and the host's old form; throws
         * [IllegalArgumentException] on anything else, a person that isn't a persona id included.
         */
        fun parse(s: String): PeerIdentity {
            val at = s.lastIndexOf(PERSON_SEPARATOR)
            if (at < 0 || !s.startsWith(PERSONA_PREFIX, startIndex = at + 1)) return parsePeer(s, person = null)
            val person = s.substring(at + 1)
            return parsePeer(s.substring(0, at), requireNotNull(PersonaId.parse(person)) { "Not a persona id: $person, in $s" })
        }

        private fun parsePeer(s: String, person: PersonaId?): PeerIdentity {
            if (s == OLD_HOST) return PeerIdentity(PeerKind.Host, "bee-host", "", person)
            AGENT.matchEntire(s)?.let { return PeerIdentity(PeerKind.Agent, it.groupValues[1], it.groupValues[2], person) }
            HUMAN.matchEntire(s)?.let { return PeerIdentity(PeerKind.Human, it.groupValues[1], "", person) }
            HOST.matchEntire(s)?.let { return PeerIdentity(PeerKind.Host, it.groupValues[1], "", person) }
            throw IllegalArgumentException("Not a peer identity: $s")
        }
    }
}

/**
 * Why an agent identity was retired (a committed `Depart`, spec §6.4). The host judges [Crashed]
 * and [Quiet]; the bridge itself proposes [Cleared] and [Left]. Only the host's two say something
 * went wrong.
 */
enum class DepartReason {
    /** Its claims link is gone, with no goodbye: the voter dropped its node. */
    Crashed,

    /** It hadn't acted for the quiet timeout, so the host declared it dead. */
    Quiet,

    /** Its session ran `/clear`, so the bridge took a fresh identity. */
    Cleared,

    /** Its session ended normally (stdin closed, or the signal Claude Code ends its MCP servers with). */
    Left,
}
