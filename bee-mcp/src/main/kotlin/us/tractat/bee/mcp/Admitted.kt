package us.tractat.bee.mcp

import io.ktor.server.application.ApplicationCall
import io.ktor.util.AttributeKey
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.PersonaId

/**
 * How the host's gate let a call through: exactly one of four ways on (`docs/architecture/access.md`
 * § The gate, bee#284). Every board, claims and MCP call that reaches its handler carries one, put
 * on the call by the gate ([of]).
 *
 * **Only the host's socket gate builds one** (`SocketGate.kt` in bee-host). bee-host depends on this
 * module, so the constructors are public and Kotlin can't stop another file calling them:
 * `AdmittedBuildersTest` reads every production class and fails on one built anywhere else.
 */
sealed interface Admitted {
    /** It came from loopback, on a board that isn't hosted, showing no key the host admits. */
    class Local : Admitted {
        override fun toString(): String = "Local"
    }

    /** It holds the join link's key, on a board where the link admits. Everyone holding the link holds this key. */
    class JoinLink : Admitted {
        override fun toString(): String = "JoinLink"
    }

    /**
     * It holds a bearer key the host admits that isn't the join link's: a paired device's legacy
     * key, the hosted owner key, or the host's own bridges' key. It admits every path, since the
     * gate can't tell a bridge's dial from a page's.
     */
    class Token : Admitted {
        override fun toString(): String = "Token"
    }

    /**
     * It proved it holds [key], and showed a pass the host finds `Valid`: on that key, or, when the
     * proof names [persona], on that persona's key. [persona] is set only for a persona the host
     * already holds a graph of, in which [key] is the persona's now (bee#302); a proof that names
     * none comes on as its device, with none.
     */
    class Keyed(val key: DidKey, val persona: PersonaId?) : Admitted {
        override fun equals(other: Any?): Boolean = other is Keyed && key == other.key && persona == other.persona

        override fun hashCode(): Int = 31 * key.hashCode() + persona.hashCode()

        override fun toString(): String = if (persona == null) "Keyed(${key.value})" else "Keyed(${key.value}, ${persona.value})"
    }

    companion object {
        /** Where the gate puts its verdict on a call it lets through. */
        val ATTRIBUTE: AttributeKey<Admitted> = AttributeKey("bee.admitted")

        /**
         * The gate's verdict on [call]. Throws when there is none: a route that reads it is behind the
         * gate, and one that isn't must fail rather than guess.
         */
        fun of(call: ApplicationCall): Admitted = call.attributes[ATTRIBUTE]
    }
}
