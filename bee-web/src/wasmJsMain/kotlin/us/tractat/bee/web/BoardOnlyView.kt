package us.tractat.bee.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.url.URLSearchParams
import kotlin.math.abs

/**
 * The board-only view (bee#168): the board as the whole tab, for a projector or a shared screen.
 *
 * - **In and out.** `?view=board` opens the page in it, so a link or a bookmark goes straight
 *   there. The `f` key toggles it and `Escape` leaves it. A key typed into a field
 *   ([typingInField]) never does either. Each toggle rewrites the tab's URL with `replaceState`,
 *   so a reload keeps the view. There is no control on the page: product.md invariant 1.
 * - **No chrome.** `:root[data-view="board"]` (index.html) hides the bar, the history strip,
 *   "Details" and each surface's header (its title and who opened it), and lays the board over the
 *   tab's whole width: one surface fills it, several share it in equal columns.
 * - **Fits the tab, and holds still.** [fit] zooms the board so it needs no scroll either way: up
 *   to [CEILING], so a short board fills a shared screen, and down to [FLOOR], below which text is
 *   too small to read and the page scrolls instead. It refits both ways only on [Occasion.Refit]:
 *   entering the view, a window resize, a switch to another tab of a Tabs, or a surface opened or
 *   closed, so a board that loses a surface grows back. Between those, a board that changes size
 *   ([Occasion.Content]) only shrinks, and only when it overflows the tab, so a card dropped on a
 *   Board or a Sketch reporting its height doesn't move it ([decide]).
 * - **The bar on request.** `i` toggles `data-reveal`, which shows the bar (the attached people)
 *   over the board without moving it; the surfaces' headers stay hidden. It never opens Join: on a
 *   hosted board its first choice shows a live join link and its QR code, which a shared screen
 *   would hand to the audience. The revealed bar keeps its own Join control for anyone who means
 *   to show it.
 * - **Escape closes before it leaves.** While the bar is revealed, or Join's panel is open,
 *   `Escape` hides those (the panel closes itself) and the view stays.
 *
 * DOM hooks: `<html data-view="board">`, `<html data-reveal>`, and `#board`'s `zoom`.
 */
internal class BoardOnlyView private constructor(private val board: HTMLElement) {
    private val root: Element = requireNotNull(document.documentElement)

    private val on: Boolean get() = root.getAttribute(VIEW_ATTRIBUTE) == BOARD
    private val revealed: Boolean get() = root.hasAttribute(REVEAL_ATTRIBUTE)

    private fun start(opened: Boolean) {
        show(opened, rewriteUrl = false)
        // Registered before Join's, which startBoard guarantees: Escape must find Join's panel still open.
        document.addEventListener("keydown", { event -> onKey(event as KeyboardEvent) })
        window.addEventListener("resize", { fit(Occasion.Refit) })
        onTabSwitch { fit(Occasion.Refit) }
        onCardsChange(board) { fit(Occasion.Refit) }
        observeSize(board) { fit(Occasion.Content) }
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
        fit(Occasion.Refit)
    }

    private fun reveal(shown: Boolean) {
        if (shown) root.setAttribute(REVEAL_ATTRIBUTE, "") else root.removeAttribute(REVEAL_ATTRIBUTE)
    }

    /** Whether Join's panel is open: it is `hidden` while closed. */
    private fun panelOpen(): Boolean = PANELS.any { id ->
        (document.getElementById(id) as? HTMLElement)?.let { !it.hidden } ?: false
    }

    /**
     * Zooms the board to fit the tab, as [decide] rules for [occasion]. A [Occasion.Content] change
     * that leaves the board inside the tab returns before touching the zoom, so a board that is
     * still settling (a Sketch's frame reporting its height) is left where it is. Otherwise it
     * removes the zoom, measures the board at full size, takes [fitScale] from that and [decide]s,
     * then shrinks a step at a time while the zoomed board, reflowed to the narrower width, still
     * overflows.
     *
     * What is guaranteed: between two [Occasion.Refit]s the zoom only goes down, and only while
     * the board overflows, so it can't swing back and forth; and a refit within [HOLD] of the
     * zoom it has leaves it alone. A board that grows past the tab, by a card or by a Sketch's
     * frame reflowing at the new zoom, still shrinks once.
     */
    private fun fit(occasion: Occasion) {
        if (!on) {
            board.style.removeProperty("zoom")
            return
        }
        val current = board.style.getPropertyValue("zoom").toDoubleOrNull() ?: 1.0
        val overflows = !fits(contentHeight(), pageWidth(), window.innerHeight, window.innerWidth)
        if (occasion == Occasion.Content && !overflows) return
        board.style.removeProperty("zoom")
        val fitted = fitScale(contentHeight(), pageWidth(), window.innerHeight, window.innerWidth)
        var scale = decide(occasion, current, fitted, overflows)
        repeat(FIT_STEPS) {
            board.style.setProperty("zoom", scale.toString())
            val next = nextScale(scale, contentHeight(), pageWidth(), window.innerHeight, window.innerWidth)
            if (next == scale) return
            scale = next
        }
        board.style.setProperty("zoom", scale.toString())
    }

    private fun urlWithView(boardOnly: Boolean): String {
        val params = URLSearchParams(window.location.search.toJsString())
        if (boardOnly) params.set(VIEW_PARAM, BOARD) else params.delete(VIEW_PARAM)
        val search = params.toString().let { if (it.isEmpty()) "" else "?$it" }
        return window.location.pathname + search + window.location.hash
    }

    internal enum class KeyAction { Toggle, Leave, Reveal, Hide, None }

    /** Why [fit] runs. */
    internal enum class Occasion {
        /**
         * Entering the view, a window resize, a tab switch, or a surface opened or closed: the
         * board may grow or shrink.
         */
        Refit,

        /** The board changed size by itself, a card dropped or a Sketch grown: it may only shrink. */
        Content,
    }

    companion object {
        /** The URL parameter, `?view=board`. */
        const val VIEW_PARAM = "view"
        private const val BOARD = "board"
        private const val VIEW_ATTRIBUTE = "data-view"
        private const val REVEAL_ATTRIBUTE = "data-reveal"

        /** Panels that close themselves on `Escape` (Join.kt). */
        private val PANELS = listOf("join-panel")

        /** The smallest zoom fitting goes to: below it, text is too small to read across a room. */
        const val FLOOR = 0.5

        /** The largest zoom fitting goes to: a short board grows to fill a shared screen, this far. */
        const val CEILING = 2.0

        /** Fitting measures, zooms and measures again, since a zoomed board reflows to a new width. */
        private const val FIT_STEPS = 12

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
         * The zoom that fits content [contentHeight] tall and [contentWidth] wide, measured at full
         * size, in a tab [viewHeight] by [viewWidth]. The board's height comes to [TARGET] of the
         * tab's, so there is room for about one more card in a Board's tallest column: up to
         * [CEILING] for a short board, down to [FLOOR] for a tall one. A board that fits at full
         * size is never made smaller than that.
         *
         * A board spans the tab's width at any zoom and reflows to it, so width only binds when
         * something in it is wider than the tab ([contentWidth] over [viewWidth]): then it shrinks,
         * here or in [fit]'s steps after a growth that reflowed too wide.
         */
        internal fun fitScale(contentHeight: Double, contentWidth: Double, viewHeight: Int, viewWidth: Int): Double {
            val byHeight = viewHeight / contentHeight * TARGET
            if (fits(contentHeight, contentWidth, viewHeight, viewWidth)) return minOf(CEILING, maxOf(1.0, byHeight))
            val byWidth = if (contentWidth > viewWidth) viewWidth / contentWidth * SHRINK_MARGIN else Double.MAX_VALUE
            return maxOf(FLOOR, minOf(byHeight, byWidth))
        }

        /**
         * The zoom to take, from the [current] one and the [fitted] one ([fitScale]), on an
         * [occasion], given whether the board [overflows] the tab at [current]:
         * - a board that overflows shrinks to [fitted] on any occasion, however small the step,
         *   or the page would scroll;
         * - on [Occasion.Refit] it moves to [fitted] either way, unless that is within [HOLD] of
         *   [current];
         * - on [Occasion.Content] a board inside the tab keeps [current]: it never grows.
         */
        internal fun decide(occasion: Occasion, current: Double, fitted: Double, overflows: Boolean): Double = when {
            overflows -> minOf(current, fitted)
            occasion == Occasion.Content -> current
            abs(fitted - current) < current * HOLD -> current
            else -> fitted
        }

        /**
         * The zoom after [scale], for content [contentHeight] by [contentWidth] in a tab
         * [viewHeight] by [viewWidth]: the same while it fits, else smaller in proportion to the
         * edge that overflows most, a shade more, never under [FLOOR].
         */
        internal fun nextScale(scale: Double, contentHeight: Double, contentWidth: Double, viewHeight: Int, viewWidth: Int): Double {
            if (fits(contentHeight, contentWidth, viewHeight, viewWidth) || scale <= FLOOR) return scale
            val shrunk = scale * minOf(viewHeight / contentHeight, viewWidth / contentWidth) * SHRINK_MARGIN
            return maxOf(FLOOR, minOf(scale - MIN_STEP, shrunk))
        }

        private fun fits(contentHeight: Double, contentWidth: Double, viewHeight: Int, viewWidth: Int): Boolean =
            contentHeight <= viewHeight && contentWidth <= viewWidth

        /** A little under the exact ratio, so rounding never leaves a one-pixel scroll. */
        private const val SHRINK_MARGIN = 0.99

        /**
         * The share of the tab's height a fitted board fills. The rest, 130px of 1080, holds one
         * more Board card at any zoom up to [CEILING]: a card's pitch is about 51px at full size,
         * 102px at 2×. Measured at 1920×1080: a 3×8 Board fits at 1.62, and a card dropped into
         * its tallest column ends it 1020px down in Chromium, 1031px in WebKit, the zoom held.
         */
        const val TARGET = 0.88

        /** A refit that would change the zoom by less than this share of it leaves the zoom alone. */
        const val HOLD = 0.03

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

/**
 * The height of what the page holds, scrolled or not, and short of the tab when it is short: the
 * body's own height, which the view leaves at its content's (index.html), not the page's, which is
 * never less than the tab.
 */
@JsFun("() => document.body.getBoundingClientRect().height")
private external fun contentHeight(): Double

/** The page's whole width, scrolled or not: more than the tab only when something overflows it. */
@JsFun("() => document.documentElement.scrollWidth")
private external fun pageWidth(): Double

/**
 * Calls [onSwitch] once a Tabs shows another tab, after it has drawn it. The stock `a2ui-tabs`
 * draws its buttons in its own light DOM and keeps the shown tab in `activeIndex`. A click on a
 * button is read before the button's own handler runs, then compared at the next frame, once the
 * element has drawn the tab the handler chose. (A promise taken in the click itself settles
 * before the handler runs: a real click checks microtasks after each listener.)
 */
@JsFun(
    """(onSwitch) => document.addEventListener('click', (event) => {
      const path = event.composedPath();
      if (!path.some((node) => node.classList?.contains('a2ui-tab-button'))) return;
      const tabs = path.find((node) => node.localName === 'a2ui-tabs');
      if (!tabs) return;
      const before = tabs.activeIndex;
      requestAnimationFrame(() => Promise.resolve(tabs.updateComplete).then(() => {
        if (tabs.activeIndex !== before) onSwitch();
      }));
    }, true)""",
)
private external fun onTabSwitch(onSwitch: () -> Unit)

/**
 * Calls [onChange] once a surface's card joins or leaves [board], at the next frame, after the
 * page has drawn it. Other children (the empty-board hint, a placeholder on its way into its card)
 * don't count. Several cards in one burst call it once.
 */
@JsFun(
    """(board, onChange) => {
      let pending = false;
      const isCard = (node) => node.classList?.contains('bee-card');
      new MutationObserver((mutations) => {
        if (pending) return;
        if (!mutations.some((m) => [...m.addedNodes, ...m.removedNodes].some(isCard))) return;
        pending = true;
        requestAnimationFrame(() => { pending = false; onChange(); });
      }).observe(board, { childList: true });
    }""",
)
private external fun onCardsChange(board: Element, onChange: () -> Unit)

/** Calls [onChange] whenever [element]'s size changes. */
@JsFun("(element, onChange) => new ResizeObserver(() => onChange()).observe(element)")
private external fun observeSize(element: Element, onChange: () -> Unit)
