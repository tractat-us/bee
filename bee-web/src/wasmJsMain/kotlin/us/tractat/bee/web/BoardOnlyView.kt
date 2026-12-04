package us.tractat.bee.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.url.URLSearchParams

/**
 * The board-only view (bee#168): the board as the whole tab, for a projector or a shared screen.
 *
 * - **In and out.** `?view=board` opens the page in it, so a link or a bookmark goes straight
 *   there. The `f` key toggles it and `Escape` leaves it. A key typed into a field
 *   ([typingInField]) never does either. Each toggle rewrites the tab's URL with `replaceState`,
 *   so a reload keeps the view. There is no control on the page: product.md invariant 1.
 * - **No chrome.** `:root[data-view="board"]` (index.html) hides the bar, the history strip and
 *   "Details", and lays the board over the tab's whole width: one surface fills it, several share
 *   it in equal columns.
 * - **Fits the tab.** While the board is taller than the tab, [fit] zooms it out until it fits,
 *   never past [FLOOR], below which text is too small to read and the page scrolls instead. It
 *   fits again whenever the tab or the board changes size.
 * - **People on request.** `i` toggles `data-reveal`, which shows the bar (the attached people)
 *   over the board. It never opens the Invite panel: on a hosted board that shows a live join
 *   link and its QR code, which a shared screen would hand to the audience. The revealed bar keeps
 *   its own Invite control for anyone who means to show it.
 * - **Escape closes before it leaves.** While the bar is revealed, or the Invite or "Bring your
 *   Claude" panel is open, `Escape` hides those (each panel closes itself) and the view stays.
 *
 * DOM hooks: `<html data-view="board">`, `<html data-reveal>`, and `#board`'s `zoom`.
 */
internal class BoardOnlyView private constructor(private val board: HTMLElement) {
    private val root: Element = requireNotNull(document.documentElement)

    private val on: Boolean get() = root.getAttribute(VIEW_ATTRIBUTE) == BOARD
    private val revealed: Boolean get() = root.hasAttribute(REVEAL_ATTRIBUTE)

    private fun start(opened: Boolean) {
        show(opened, rewriteUrl = false)
        document.addEventListener("keydown", { event -> onKey(event as KeyboardEvent) })
        window.addEventListener("resize", { fit() })
        observeSize(board) { fit() }
    }

    private fun onKey(event: KeyboardEvent) {
        if (event.defaultPrevented || event.repeat || event.ctrlKey || event.metaKey || event.altKey) return
        when (keyAction(event.key, typingInField(event), on, revealed || (on && panelOpen()))) {
            KeyAction.Toggle -> show(!on)
            KeyAction.Leave -> show(false)
            KeyAction.Reveal -> reveal(!revealed)
            KeyAction.Hide -> reveal(false)
            KeyAction.None -> return
        }
        event.preventDefault()
    }

    private fun show(boardOnly: Boolean, rewriteUrl: Boolean = true) {
        if (!boardOnly) reveal(false)
        if (boardOnly) root.setAttribute(VIEW_ATTRIBUTE, BOARD) else root.removeAttribute(VIEW_ATTRIBUTE)
        if (rewriteUrl) window.history.replaceState(null, "", urlWithView(boardOnly))
        fit()
    }

    private fun reveal(shown: Boolean) {
        if (shown) root.setAttribute(REVEAL_ATTRIBUTE, "") else root.removeAttribute(REVEAL_ATTRIBUTE)
    }

    /** Whether the Invite or "Bring your Claude" panel is open: each is `hidden` while closed. */
    private fun panelOpen(): Boolean = PANELS.any { id ->
        (document.getElementById(id) as? HTMLElement)?.let { !it.hidden } ?: false
    }

    /** Zooms the board out until the page needs no vertical scroll, from 1 down to [FLOOR]. */
    private fun fit() {
        board.style.removeProperty("zoom")
        if (!on) return
        var scale = 1.0
        repeat(FIT_STEPS) {
            val next = nextScale(scale, contentHeight = pageHeight(), viewHeight = window.innerHeight)
            if (next == scale) return
            scale = next
            board.style.setProperty("zoom", scale.toString())
        }
    }

    private fun urlWithView(boardOnly: Boolean): String {
        val params = URLSearchParams(window.location.search.toJsString())
        if (boardOnly) params.set(VIEW_PARAM, BOARD) else params.delete(VIEW_PARAM)
        val search = params.toString().let { if (it.isEmpty()) "" else "?$it" }
        return window.location.pathname + search + window.location.hash
    }

    internal enum class KeyAction { Toggle, Leave, Reveal, Hide, None }

    companion object {
        /** The URL parameter, `?view=board`. */
        const val VIEW_PARAM = "view"
        private const val BOARD = "board"
        private const val VIEW_ATTRIBUTE = "data-view"
        private const val REVEAL_ATTRIBUTE = "data-reveal"

        /** Panels that close themselves on `Escape` (Invite.kt, BringYourClaude.kt). */
        private val PANELS = listOf("invite", "bring-claude")

        /** The smallest zoom fitting goes to: below it, text is too small to read across a room. */
        const val FLOOR = 0.5

        /** Fitting measures, zooms and measures again, since a zoomed-out board reflows narrower. */
        private const val FIT_STEPS = 8

        /** Starts the view on [board], open at once if [params] ask for it. */
        fun start(board: HTMLElement, params: URLSearchParams) {
            BoardOnlyView(board).start(opened = params.get(VIEW_PARAM) == BOARD)
        }

        /**
         * What [key] does, given whether it was typed into a field, the view is on, and something
         * [revealed] sits over the board: the people, or an open panel. Caps Lock's `F` is `f`.
         */
        internal fun keyAction(key: String, inField: Boolean, on: Boolean, revealed: Boolean): KeyAction = when {
            inField -> KeyAction.None
            key == "f" || key == "F" -> KeyAction.Toggle
            key == "i" && on -> KeyAction.Reveal
            key == "Escape" && revealed -> KeyAction.Hide
            key == "Escape" && on -> KeyAction.Leave
            else -> KeyAction.None
        }

        /**
         * The zoom after [scale], for a page [contentHeight] tall in a tab [viewHeight] tall: the
         * same while it fits, else smaller in proportion, a shade more, never under [FLOOR].
         */
        internal fun nextScale(scale: Double, contentHeight: Int, viewHeight: Int): Double {
            if (contentHeight <= viewHeight || scale <= FLOOR) return scale
            val shrunk = scale * viewHeight / contentHeight * SHRINK_MARGIN
            return maxOf(FLOOR, minOf(scale - MIN_STEP, shrunk))
        }

        /** A little under the exact ratio, so rounding never leaves a one-pixel scroll. */
        private const val SHRINK_MARGIN = 0.99

        /** The least a step shrinks by, so fitting always gets somewhere. */
        private const val MIN_STEP = 0.01
    }
}

/** Whether [event] was typed into a text field, here or inside a component's shadow root. */
@JsFun(
    """(event) => {
      const target = event.composedPath()[0];
      return !!target && (target.isContentEditable === true || ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName));
    }""",
)
private external fun typingInField(event: Event): Boolean

/** The page's whole height, scrolled or not. */
@JsFun("() => document.documentElement.scrollHeight")
private external fun pageHeight(): Int

/** Calls [onChange] whenever [element]'s size changes. */
@JsFun("(element, onChange) => new ResizeObserver(() => onChange()).observe(element)")
private external fun observeSize(element: Element, onChange: () -> Unit)
