package us.tractat.bee.web

import kotlinx.browser.document
import org.w3c.dom.Element
import us.tractat.bee.core.PeerIdentity
import us.tractat.bee.core.PeerKind

/**
 * How the page shows a peer, wherever it names one: the bar's chips, a card's opener, its claim
 * badges, and the Details records. bee-notions' `peer-look.js` shows Chat's authors and Poll's
 * voters the same way; keep the two in step.
 *
 * - **An agent reads `🤖 <name>`** ([label]), from its kind, so it costs no prompt and no agent can
 *   leave it off and pass as a person. A person and the host read as their name alone.
 * - **The instance shows only when two agents look alike** ([alike]): when more than one agent
 *   identity the page shows has one name (a person's Claude and Codex, or two Claude sessions),
 *   each reads `🤖 iain #6b3c`, its instance's first four hex, so a claim badge or an unheard line
 *   says which one. Otherwise it is left off: the 🤖 is what tells the person alex from a session
 *   named alex. The whole identity is always each name's tooltip and its `data-peer`.
 * - **Each peer has its own colour** ([hue]): one of [HUES] slots, the page's `--peer-0`… tokens,
 *   which its name is drawn in. Each reads as text on the page's backgrounds, light and dark. It comes from the name alone, so it is the same on every
 *   viewer's page and across reloads. A person's agents take the slot [HUES]/2 on from theirs, so
 *   a person and their agent never share one; two different names can. The host has none.
 */
internal object PeerLook {
    /** How many colours peers are drawn in: `--peer-0` to `--peer-7` in the page's CSS. */
    const val HUES: Int = 8

    /** What marks an agent's name. */
    const val AGENT_MARK: String = "🤖"

    /**
     * [identity]'s name as the page shows it: `🤖 iain` for an agent, `iain` for a person. An agent
     * whose name is in [alike] reads `🤖 iain #6b3c`.
     */
    fun label(identity: PeerIdentity, alike: Set<String>): String = when (identity.kind) {
        PeerKind.Agent ->
            if (identity.name in alike) "$AGENT_MARK ${identity.name} #${identity.instance.take(SHOWN_INSTANCE)}" else "$AGENT_MARK ${identity.name}"
        PeerKind.Human, PeerKind.Host -> identity.name
    }

    /** The names more than one distinct agent identity among [shown] has: the ones [label] adds an instance to. */
    fun alike(shown: Iterable<PeerIdentity>): Set<String> =
        shown.filter { it.kind == PeerKind.Agent }.distinct().groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys

    /** [identity]'s colour slot, `0 until` [HUES]; null for the host, which the page draws uncoloured. */
    fun hue(identity: PeerIdentity): Int? {
        val own = (nameHash(identity.name) % HUES.toUInt()).toInt()
        return when (identity.kind) {
            PeerKind.Human -> own
            PeerKind.Agent -> (own + HUES / 2) % HUES
            PeerKind.Host -> null
        }
    }

    /**
     * [identity] as a `span.bee-who` with [className]: its [label] given [alike], its [hue] as
     * `data-hue` (the page's CSS colours it), and the whole identity as `data-peer` and its tooltip.
     */
    fun element(identity: PeerIdentity, className: String, alike: Set<String>): Element = document.createElement("span").also {
        it.className = "$className $WHO_CLASS"
        it.setAttribute("data-peer", identity.toString())
        it.setAttribute("title", identity.toString())
        hue(identity)?.let { hue -> it.setAttribute(HUE, hue.toString()) }
        it.textContent = label(identity, alike)
    }

    const val WHO_CLASS: String = "bee-who"
    const val HUE: String = "data-hue"

    /** How many of an agent's instance hex digits [label] shows, when it shows them. */
    private const val SHOWN_INSTANCE = 4

    /**
     * FNV-1a over [name]'s UTF-16 units, then MurmurHash3's finalizer, which spreads short names
     * over the low bits [hue] takes. `peer-look.js`'s `nameHash` computes the same.
     */
    private fun nameHash(name: String): UInt {
        var hash = name.fold(FNV_OFFSET) { h, c -> (h xor c.code.toUInt()) * FNV_PRIME }
        hash = (hash xor (hash shr 16)) * 0x85ebca6bu
        hash = (hash xor (hash shr 13)) * 0xc2b2ae35u
        return hash xor (hash shr 16)
    }

    private const val FNV_OFFSET: UInt = 2166136261u
    private const val FNV_PRIME: UInt = 16777619u
}
