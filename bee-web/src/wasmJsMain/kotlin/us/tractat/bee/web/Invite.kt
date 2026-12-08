package us.tractat.bee.web

import kotlinx.browser.document
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.url.URL
import us.tractat.bee.core.InviteLinks
import us.tractat.bee.core.InviteRefusal
import us.tractat.bee.core.InviteWire
import us.tractat.bee.core.MintedInvite

/** Where the phone pane's link comes from. */
internal sealed interface InviteSource {
    /** A `--lan` host's join link: the same every time the pane opens. */
    class Fixed(val links: InviteLinks) : InviteSource

    /**
     * A hosted board's (bee#215): [mint] asks the host for the tab's invite, which the host gives
     * back while it still works or replaces with a new one, and calls back with it or with why
     * not. The pane asks each time it is shown, so it never shows a link that stopped working.
     */
    class Minted(val mint: (done: (Result<MintedInvite>) -> Unit) -> Unit) : InviteSource
}

/**
 * What Join's "A phone or laptop" choice shows, from how the host answered `GET` [InviteLinks.PATH]
 * ([of]): a join link to [Scan], or, where no phone could join through this page, why not and what
 * to do, in one or two plain sentences ([Unreachable]).
 */
internal sealed interface PhoneChoice {
    /** A join link to show as a QR code: a `--lan` host's own machine, or any admitted page on a hosted board. */
    class Scan(val source: InviteSource) : PhoneChoice

    /** No link this page can show: [why] says why and what to do, each command in it between backticks. */
    data class Unreachable(val why: String) : PhoneChoice {
        /** [why] as it reads on the page, without the backticks. */
        val plain: String get() = why.replace("`", "")
    }

    companion object {
        /**
         * A host on loopback alone, which answers 404: `bee-up --local`, or `bee-host` without
         * `--lan`. The page can't tell which started it, so it names both.
         */
        val LOOPBACK = Unreachable(
            "This board answers only on this computer. To join from a phone on the same Wi-Fi, " +
                "restart it with `bee-up` (without `--local`), or `bee-host --lan`.",
        )

        /**
         * A `--lan` host asked by a page other than its owner's own (another device, or a keyed tab),
         * which answers 403 ([InviteRefusal.Reason.NotTheOwnersPage]); also any 403 that doesn't say
         * why, from an older host or a proxy.
         */
        val ELSEWHERE = Unreachable("Only the board's own computer can show a code to scan. Open Join there to bring in a phone.")

        /**
         * A hosted board that no longer admits this tab's key (it forgot its devices, say), which
         * answers 403 ([InviteRefusal.Reason.NotAdmitted]). A reload keeps the key, so the way back
         * is the page's own re-pair control, which shows while the tab is offline.
         */
        val NOT_ADMITTED = Unreachable("This tab is no longer admitted to the board. Choose “Pair this screen again” to pair it afresh.")

        /** No host answered, or not with links. */
        val UNANSWERED = Unreachable("Couldn't ask the board for a join link. Reload the page to try again.")

        /**
         * The choice for the host's answer, its [status] (0 when no host answered) and [text].
         * Links to join on the room's network are shown as given; a hosted board's link is minted
         * each time the pane is shown, through [minted].
         */
        fun of(status: Int, text: String?, minted: () -> InviteSource.Minted): PhoneChoice {
            val links = text?.takeIf { status == HTTP_OK }?.let { decodeOrNull(InviteLinks.serializer(), it) }
            return when {
                links != null -> Scan(
                    when (links.joins) {
                        InviteLinks.Joins.OnThisNetwork -> InviteSource.Fixed(links)
                        InviteLinks.Joins.Anywhere -> minted()
                    },
                )
                status == HTTP_NOT_FOUND -> LOOPBACK
                status == HTTP_FORBIDDEN -> when (refusalOf(text)) {
                    InviteRefusal.Reason.NotAdmitted -> NOT_ADMITTED
                    InviteRefusal.Reason.NotTheOwnersPage, null -> ELSEWHERE
                }
                else -> UNANSWERED
            }
        }

        /** Why a 403's [text] says the host refused, or null when it doesn't say in words this page knows. */
        internal fun refusalOf(text: String?): InviteRefusal.Reason? = text?.let { decodeOrNull(InviteRefusal.serializer(), it) }?.refused

        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
    }
}

/**
 * Join's "A phone or laptop" pane, `#invite`, in [container]: a join link as a QR code to scan
 * from a phone or a laptop, the link as text with Copy, and the host's other links; or, where no
 * phone can join through this page, why not ([PhoneChoice.Unreachable]).
 *
 * - **Only from the host, which says who may invite.** The links come from `GET`
 *   [InviteLinks.PATH], which a `--lan` host answers on its own machine alone, and a
 *   `--public-url` host to any page it admitted, since any admitted person can admit anyone
 *   (bee#145).
 * - **A hosted board's link admits whoever opens it, for a day** (bee#215). The pane mints it each
 *   time it is [shown] ([InviteSource.Minted]): the public URL with a secret in its fragment. The
 *   pane says so under the code, since on a shared screen the audience can scan it too.
 * - **On a `--lan` host, what to do when a phone can't open the link.** An office or guest network
 *   may keep devices from reaching each other, and a managed firewall may block the host; the page
 *   can't see either from its side. One quiet line under the code says so, and that a hosted board
 *   joins across networks, linking to the docs' troubleshooting ([NETWORK_HELP_URL]).
 * - **The phone's name, only when asked for.** A link carries no name, so whoever opens it joins
 *   as `human:guest`, until they add `?name=`. "Name on the phone" puts one in the link, as the
 *   page opening it reads it: `?k=…&name=<name>` on a `--lan` host, and `/?name=<name>#i=…` on a
 *   hosted board, where it fills in the name the invite asks for. Blank, as it starts each time the
 *   pane is shown, the link is the host's as given: the viewer's own name never goes into a code
 *   on a shared screen, where anyone in the room could scan it and join as them. A name the board
 *   wouldn't take ([InviteWire.nameOrNull]) shows no code, and says why.
 * - **Legible across a room.** The code is an SVG, [QR_PIXELS] a side or the panel's width,
 *   dark on white whatever the page's theme, with the standard's four-module quiet zone.
 *
 * DOM hooks: `#invite` (`hidden` while the other choice shows, `tabindex="0"` while it holds only
 * words), its `#invite-qr` (an `<svg>` whose `data-text` is the link it encodes), `#invite-scan`,
 * `#invite-name` (the phone's name), `#invite-link`, `#invite-copy`, `#invite-copied`, when the host has more links
 * `#invite-others`, on a `--lan` host `#invite-network` (with its link, `#invite-network-help`), and in place of all of those `#invite-unreachable`.
 */
internal class InvitePane(container: Element) {
    val pane: HTMLElement = (element("div", PANE_ID) as HTMLElement).also { container.appendChild(it) }
    private val code: Element = element("div", "invite-code")
    private val scan: Element = element("p", "invite-scan")
    private val network: Element = element("p", "invite-network").also { hint ->
        hint.appendChild(document.createTextNode("If it won't open on the phone, "))
        hint.appendChild(
            element("a", "invite-network-help").also {
                it.textContent = "this network may keep devices from reaching this computer"
                it.setAttribute("href", NETWORK_HELP_URL)
                // A new tab, so a click never takes this tab off a live board.
                it.setAttribute("target", "_blank")
                it.setAttribute("rel", "noopener")
            },
        )
        hint.appendChild(document.createTextNode(". A hosted board at bee.tractat.us joins across networks."))
    }
    private val line: Element = element("code", "invite-link")
    private val row: Element = element("div", "invite-line").also { row ->
        row.appendChild(line)
        row.appendChild(
            element("button", "invite-copy").also {
                it.textContent = "Copy"
                it.setAttribute("type", "button")
                it.addEventListener("click", { copy() })
            },
        )
    }
    private val name: HTMLInputElement = (element("input", "invite-name") as HTMLInputElement).also {
        it.type = "text"
        it.maxLength = InviteWire.MAX_NAME
        it.autocomplete = "off"
        it.spellcheck = false
        it.addEventListener("input", { display() })
    }
    private val naming: Element = element("label", "invite-naming").also { label ->
        label.appendChild(element("span", "").also { it.textContent = "Name on the phone" })
        label.appendChild(name)
    }
    private val copied: Element = element("p", "invite-copied").also { it.setAttribute("aria-live", "polite") }
    private val others: Element = element("ul", "invite-others").also {
        it.setAttribute("aria-label", "The same link at the host's other addresses")
    }

    /** What the host answered, once it has. */
    private var choice: PhoneChoice? = null

    /** The host's links, as given, once it has them: what [display] puts the phone's name in. */
    private var links: InviteLinks? = null

    /** The link the pane shows, once it has one. */
    private var shown: String? = null

    /** How many mints the pane has asked for: only the answer to the latest is shown. */
    private var asked = 0

    init {
        pane.appendChild(element("p", "invite-asking").also { it.textContent = ASKING })
        focusable(true)
    }

    /** A tab panel with nothing in it to focus takes focus itself, so a keyboard reaches its text (ARIA tabs pattern). */
    private fun focusable(itself: Boolean) {
        if (itself) pane.setAttribute("tabindex", "0") else pane.removeAttribute("tabindex")
    }

    /** Fills the pane with what the host answered. */
    fun answer(choice: PhoneChoice) {
        this.choice = choice
        while (pane.firstChild != null) pane.removeChild(pane.firstChild!!)
        // A code comes with Copy, to focus; an explanation has nothing to.
        focusable(choice is PhoneChoice.Unreachable)
        when (choice) {
            is PhoneChoice.Unreachable -> pane.appendChild(
                element("p", "invite-unreachable").also { why ->
                    // Between backticks, a command: set in code, so it never breaks across lines.
                    choice.why.split("`").forEachIndexed { index, part ->
                        why.appendChild(if (index % 2 == 1) element("code", "").also { it.textContent = part } else document.createTextNode(part))
                    }
                },
            )
            is PhoneChoice.Scan -> {
                pane.appendChild(code)
                pane.appendChild(scan.also { it.textContent = scanText(choice.source) })
                if (onThisNetwork(choice.source)) pane.appendChild(network)
                pane.appendChild(naming)
                pane.appendChild(row)
                pane.appendChild(copied)
                if (choice.source is InviteSource.Fixed) show(choice.source.links)
            }
        }
    }

    /** The pane came into view: a hosted board's link is asked for each time, and the host gives the tab's back while it works. */
    fun shown() {
        val source = (choice as? PhoneChoice.Scan)?.source
        if (source is InviteSource.Minted) mint(source)
    }

    /** The pane left view. */
    fun hidden() {
        copied.textContent = ""
        // Each showing starts with no name in the link: one typed for one phone isn't left in the code for the next.
        name.value = ""
        display()
    }

    /**
     * Asks for the tab's link, showing none until the host answers: the last one shown may have
     * stopped working since. Asks can overlap (the pane closed and reopened before an answer came),
     * and their answers can arrive in either order, so only the latest ask's is shown.
     */
    private fun mint(source: InviteSource.Minted) {
        val ask = ++asked
        links = null
        unshow(ASKING)
        source.mint { result ->
            if (ask == asked) {
                result.fold(
                    onSuccess = { invite -> show(InviteLinks(numeric = emptyList(), named = invite.link, joins = InviteLinks.Joins.Anywhere)) },
                    onFailure = { failure -> unshow(failure.message ?: "Couldn't make a link. Close this and try again.") },
                )
            }
        }
    }

    /** Takes the link off show, code, other addresses and all, and says [why] in its place. */
    private fun unshow(why: String) {
        shown = null
        while (code.firstChild != null) code.removeChild(code.firstChild!!)
        while (others.firstChild != null) others.removeChild(others.firstChild!!)
        others.remove()
        line.textContent = why
    }

    /** Shows the host's [links], with the phone's name in them if one is typed. */
    private fun show(links: InviteLinks) {
        this.links = links
        display()
    }

    /** Shows the host's links with the phone's name in them, or as given while it's blank, or no code while it's one the board wouldn't take. */
    private fun display() {
        val given = links ?: return
        val typed = name.value
        if (typed.isBlank()) return display(given)
        val person = InviteWire.nameOrNull(typed) ?: return unshow(NAME_RULE)
        display(InviteLinks(given.numeric.map { withName(it, person) }, given.named?.let { withName(it, person) }, given.joins))
    }

    /** Shows [links]: the primary one as a code and as text, and the rest in a list. */
    private fun display(links: InviteLinks) {
        shown = links.primary
        while (code.firstChild != null) code.removeChild(code.firstChild!!)
        code.appendChild(qrSvg(links.primary))
        line.textContent = links.primary
        while (others.firstChild != null) others.removeChild(others.firstChild!!)
        val rest = (links.numeric + listOfNotNull(links.named)).distinct() - links.primary
        rest.forEach { other -> others.appendChild(element("li", "").also { it.textContent = other }) }
        if (rest.isEmpty()) others.remove() else pane.appendChild(others)
    }

    private fun copy() {
        val link = shown ?: return
        writeClipboard(link) { written ->
            copied.textContent = when {
                written || selectAndCopy(line) -> "Copied."
                else -> "Selected: press ${copyKeys()} to copy."
            }
        }
    }

    companion object {
        private const val PANE_ID = "invite"

        /** What the pane says while it waits for the host. */
        private const val ASKING = "Asking the board for a join link…"
        private const val SVG_NS = "http://www.w3.org/2000/svg"

        /** The code's side on screen, in CSS pixels, when the panel is that wide. */
        private const val QR_PIXELS = 320

        /** The standard's light margin around the symbol, in modules. */
        private const val QUIET_ZONE = 4

        /** Where [network]'s link goes: try bee's troubleshooting, whose first entry is a link a phone or laptop can't open. */
        const val NETWORK_HELP_URL: String = "${PageShell.DOCS_URL}try-bee/#when-it-doesnt-work"

        /** Whether [source] is a `--lan` host's link, which only a device that can reach this computer opens. */
        private fun onThisNetwork(source: InviteSource): Boolean =
            source is InviteSource.Fixed && source.links.joins == InviteLinks.Joins.OnThisNetwork

        /** Where a device that scans the code can join from, and for a hosted board's minted link, for how long (bee#145, bee#215). */
        private fun scanText(source: InviteSource): String = when (source) {
            is InviteSource.Fixed -> when (source.links.joins) {
                InviteLinks.Joins.OnThisNetwork -> "Scan to join on a phone or laptop on this network."
                InviteLinks.Joins.Anywhere -> "Scan to join on a phone or laptop."
            }
            is InviteSource.Minted -> "Scan to join on a phone or laptop. Anyone with this link can join, for a day."
        }

        /**
         * [link] with [person] in its query as `name=`, which the page that opens it reads: beside
         * a `--lan` host's `k=`, and before a hosted board's fragment, which the browser keeps.
         */
        private fun withName(link: String, person: String): String = URL(link).also { it.searchParams.set("name", person) }.href

        private fun element(tag: String, id: String): Element = document.createElement(tag).also { if (id.isNotEmpty()) it.id = id }

        private fun svgElement(tag: String, vararg attributes: Pair<String, String>): Element =
            document.createElementNS(SVG_NS, tag).also { svg -> attributes.forEach { (name, value) -> svg.setAttribute(name, value) } }

        /** [text] as a QR code: one white square, one path of dark modules, crisp at any scale. */
        private fun qrSvg(text: String): Element {
            val code = QrCode.of(text)
            val side = code.size + 2 * QUIET_ZONE
            val modules = buildString {
                for (row in 0 until code.size) {
                    for (column in 0 until code.size) {
                        if (code.dark(row, column)) append("M${column + QUIET_ZONE},${row + QUIET_ZONE}h1v1h-1z")
                    }
                }
            }
            return document.createElementNS(SVG_NS, "svg").also { svg ->
                svg.id = "invite-qr"
                svg.setAttribute("viewBox", "0 0 $side $side")
                svg.setAttribute("width", "$QR_PIXELS")
                svg.setAttribute("height", "$QR_PIXELS")
                svg.setAttribute("shape-rendering", "crispEdges")
                svg.setAttribute("role", "img")
                svg.setAttribute("aria-label", "QR code of the join link")
                svg.setAttribute("data-text", text)
                svg.appendChild(svgElement("rect", "width" to "$side", "height" to "$side", "fill" to "#fff"))
                svg.appendChild(svgElement("path", "d" to modules, "fill" to "#000"))
            }
        }
    }
}
