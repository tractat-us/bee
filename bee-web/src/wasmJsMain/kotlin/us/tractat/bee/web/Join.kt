package us.tractat.bee.web

import kotlinx.browser.document
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.KeyboardEvent

/**
 * "Join": one control in the page's bar for bringing someone onto the board. Its panel offers two
 * choices, as two tabs at its top:
 *
 * - **"A phone or laptop"** ([InvitePane], `#invite`), shown first: the host's join link as a QR
 *   code, or, where no phone can join through this page, why not and what to do ([PhoneChoice]).
 *   [phone] fills it once the host answers.
 * - **"A Claude"** ([ClaudePane], `#bring-claude`): the lines that point a Claude or Codex session
 *   at the board.
 *
 * A room screen has neither, since no person there brings anyone and its key is the room's own, so
 * it gets no Join at all.
 *
 * - **The panel never covers the board.** It sits in the page's flow under the bar, as `#problem`
 *   does, and pushes the board down while open. Its ×, the control again, or Escape closes it.
 * - **Opening shows the phone choice.** The control always opens on "A phone or laptop"; the empty
 *   board's hint ([opener]) opens on "A Claude".
 *
 * - **Tabs by keyboard too.** The tabs follow the ARIA tabs pattern: the selected one alone is in
 *   the Tab order, and the arrow keys, Home and End switch between them.
 *
 * DOM hooks: `#join-toggle` (`aria-expanded`), `#join-panel` (`hidden`), `#join-close`, the tabs
 * `#join-phone` and `#join-claude` (`aria-selected`, `tabindex`), and the panes `#invite` and `#bring-claude`
 * (each `hidden` while the other shows); [opener] makes a `.bring-claude-open` button for elsewhere.
 */
internal class Join(shell: PageShell, command: McpCommand) {
    private val toggle: HTMLElement = (element("button", "join-toggle") as HTMLElement).also {
        it.textContent = "Join"
        it.setAttribute("type", "button")
        it.setAttribute("aria-controls", PANEL_ID)
        it.setAttribute("aria-expanded", "false")
        shell.bar.insertBefore(it, shell.status)
    }
    private val panel: HTMLElement = (element("section", PANEL_ID) as HTMLElement).also {
        it.setAttribute("aria-label", "Join")
        it.hidden = true
        requireNotNull(shell.problem.parentElement) { "#problem isn't on the page." }.insertBefore(it, shell.problem.nextSibling)
    }
    private val phoneTab: HTMLElement = tab("join-phone", "A phone or laptop", "invite") { show(Choice.Phone) }
    private val claudeTab: HTMLElement = tab("join-claude", "A Claude", "bring-claude") { show(Choice.Claude) }
    private val invite: InvitePane
    private val claude: ClaudePane

    /** The choice on show, while the panel is open. */
    private var choice: Choice? = null

    init {
        panel.appendChild(heading())
        panel.appendChild(
            element("div", "join-tabs").also { tabs ->
                tabs.setAttribute("role", "tablist")
                tabs.appendChild(phoneTab)
                tabs.appendChild(claudeTab)
                tabs.addEventListener("keydown", { event -> onTabKey(event as KeyboardEvent) })
            },
        )
        invite = InvitePane(panel).also { it.pane.asTabPanel("join-phone") }
        claude = ClaudePane(panel, command).also { it.pane.asTabPanel("join-claude") }
        toggle.addEventListener("click", { if (panel.hidden) show(Choice.Phone) else close() })
        // Registered after BoardOnlyView's, which startBoard guarantees: that one must see Escape
        // while the panel is still open, to keep the board-only view rather than leave it.
        document.addEventListener("keydown", { event ->
            if ((event as KeyboardEvent).key == "Escape" && !panel.hidden) close()
        })
    }

    /** The host's answer for the phone choice. */
    fun phone(answer: PhoneChoice) {
        invite.answer(answer)
        if (choice == Choice.Phone) invite.shown()
    }

    /** A button that opens Join on "A Claude", for a place other than the bar (the empty board's hint). */
    fun opener(): Element = element("span", "").also { offer ->
        offer.className = "bring-claude-offer"
        offer.appendChild(document.createTextNode("No session here yet? "))
        offer.appendChild(
            element("button", "").also {
                it.className = "bring-claude-open"
                it.setAttribute("type", "button")
                it.textContent = "Bring your Claude"
                it.addEventListener("click", { show(Choice.Claude) })
            },
        )
    }

    private fun heading(): Element = element("header", "join-head").also { head ->
        head.appendChild(element("strong", "").also { it.textContent = "Join" })
        head.appendChild(
            element("button", "join-close").also {
                it.textContent = "×"
                it.setAttribute("type", "button")
                it.setAttribute("aria-label", "Close")
                it.addEventListener("click", { close() })
            },
        )
    }

    /** Opens the panel on [shown], or switches to it. */
    private fun show(shown: Choice) {
        if (choice == shown && !panel.hidden) return
        panel.hidden = false
        toggle.setAttribute("aria-expanded", "true")
        choice = shown
        select(phoneTab, invite.pane, shown == Choice.Phone)
        select(claudeTab, claude.pane, shown == Choice.Claude)
        if (shown == Choice.Phone) {
            claude.hidden()
            invite.shown()
        } else {
            invite.hidden()
        }
    }

    /**
     * The tabs' keys, as the ARIA tabs pattern has them: the arrows move to the other tab, Home to
     * the first and End to the last, each showing its pane at once, and focus follows.
     */
    private fun onTabKey(event: KeyboardEvent) {
        val next = when (event.key) {
            "ArrowLeft", "ArrowRight" -> if (choice == Choice.Phone) Choice.Claude else Choice.Phone
            "Home" -> Choice.Phone
            "End" -> Choice.Claude
            else -> return
        }
        event.preventDefault()
        show(next)
        (if (next == Choice.Phone) phoneTab else claudeTab).focus()
    }

    private fun close() {
        panel.hidden = true
        toggle.setAttribute("aria-expanded", "false")
        choice = null
        invite.hidden()
        claude.hidden()
    }

    private enum class Choice { Phone, Claude }

    private companion object {
        const val PANEL_ID = "join-panel"

        /** Shows or hides [tab]'s [pane]; only the selected tab is in the page's Tab order. */
        fun select(tab: HTMLElement, pane: HTMLElement, selected: Boolean) {
            tab.setAttribute("aria-selected", selected.toString())
            tab.setAttribute("tabindex", if (selected) "0" else "-1")
            pane.hidden = !selected
        }

        fun tab(id: String, label: String, controls: String, onClick: () -> Unit): HTMLElement =
            (element("button", id) as HTMLElement).also {
                it.textContent = label
                it.setAttribute("type", "button")
                it.setAttribute("role", "tab")
                it.setAttribute("aria-controls", controls)
                it.setAttribute("aria-selected", "false")
                it.setAttribute("tabindex", "-1")
                it.addEventListener("click", { onClick() })
            }

        fun HTMLElement.asTabPanel(labelledBy: String) {
            setAttribute("role", "tabpanel")
            setAttribute("aria-labelledby", labelledBy)
            hidden = true
        }

        fun element(tag: String, id: String): Element = document.createElement(tag).also { if (id.isNotEmpty()) it.id = id }
    }
}
