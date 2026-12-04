package us.tractat.bee.web

import us.tractat.bee.web.BoardOnlyView.KeyAction
import us.tractat.kuilt.test.assertAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The board-only view's keys and its fit (bee#168). e2e/board-only-view.spec.mjs holds it on a real page. */
class BoardOnlyViewTest {
    private fun key(key: String, inField: Boolean = false, on: Boolean = false, revealed: Boolean = false) =
        BoardOnlyView.keyAction(key, inField, on, revealed)

    @Test
    fun fTogglesTheViewEitherWay() {
        assertAll(
            { assertEquals(KeyAction.Toggle, key("f", on = false)) },
            { assertEquals(KeyAction.Toggle, key("f", on = true)) },
            { assertEquals(KeyAction.Toggle, key("F", on = false)) },
        )
    }

    @Test
    fun aKeyTypedIntoAFieldDoesNothing() {
        assertAll(
            { assertEquals(KeyAction.None, key("f", inField = true)) },
            { assertEquals(KeyAction.None, key("i", inField = true, on = true)) },
            { assertEquals(KeyAction.None, key("Escape", inField = true, on = true)) },
        )
    }

    @Test
    fun escapeHidesThePeopleFirstThenLeaves() {
        assertAll(
            { assertEquals(KeyAction.Hide, key("Escape", on = true, revealed = true)) },
            { assertEquals(KeyAction.Leave, key("Escape", on = true)) },
            { assertEquals(KeyAction.None, key("Escape", on = false)) },
        )
    }

    @Test
    fun iShowsThePeopleOnlyInTheView() {
        assertAll(
            { assertEquals(KeyAction.Reveal, key("i", on = true)) },
            { assertEquals(KeyAction.Reveal, key("i", on = true, revealed = true)) },
            { assertEquals(KeyAction.None, key("i", on = false)) },
        )
    }

    /** [BoardOnlyView.nextScale] in a 1280×720 tab, for content as wide as the tab. */
    private fun next(scale: Double, height: Int, width: Int = 1280) =
        BoardOnlyView.nextScale(scale, height.toDouble(), width.toDouble(), viewHeight = 720, viewWidth = 1280)

    /** [BoardOnlyView.fitScale] in a 1920×1080 tab, for content as wide as the tab. */
    private fun fit(scale: Double, height: Double, width: Double = 1920.0) =
        BoardOnlyView.fitScale(scale, height, width, viewHeight = 1080, viewWidth = 1920)

    @Test
    fun aBoardThatFitsKeepsItsSizeWhileShrinking() {
        assertEquals(1.0, next(1.0, height = 720))
    }

    @Test
    fun aTallBoardShrinksInProportionButNeverPastTheFloor() {
        val twiceTheTab = next(1.0, height = 1440)
        assertAll(
            { assertTrue(twiceTheTab < 0.5 + 0.001 && twiceTheTab >= BoardOnlyView.FLOOR, "$twiceTheTab") },
            { assertEquals(BoardOnlyView.FLOOR, next(1.0, height = 7200)) },
            { assertEquals(BoardOnlyView.FLOOR, next(BoardOnlyView.FLOOR, height = 7200)) },
        )
    }

    @Test
    fun aTallBoardAboveTheFloorShrinksInProportion() {
        // 720 / 1000, less the 1% margin: 0.72 × 0.99.
        assertEquals(0.7128, next(1.0, height = 1000), absoluteTolerance = 1e-9)
    }

    @Test
    fun aSlightOverflowStillShrinksBySomething() {
        assertTrue(next(1.0, height = 721) <= 0.99, "${next(1.0, height = 721)}")
    }

    @Test
    fun aShortBoardGrowsInProportionUpToTheCeiling() {
        assertAll(
            // A tab that ends 690px down a 1080px tab: 1080 / 690, less the 1% margin.
            { assertEquals(1080.0 / 690 * 0.99, fit(1.0, height = 690.0), absoluteTolerance = 1e-9) },
            { assertEquals(BoardOnlyView.CEILING, fit(1.0, height = 300.0)) },
            { assertEquals(BoardOnlyView.CEILING, fit(BoardOnlyView.CEILING, height = 600.0)) },
        )
    }

    @Test
    fun aBoardWiderThanTheTabShrinksToItsWidth() {
        // As tall as half the tab, so height alone would grow it; 2400px wide binds it: 1920 / 2400 × 0.99.
        assertAll(
            { assertEquals(0.792, fit(1.0, height = 540.0, width = 2400.0), absoluteTolerance = 1e-9) },
            { assertEquals(0.792, next(1.0, height = 360, width = 1600), absoluteTolerance = 1e-9) },
        )
    }

    @Test
    fun aGrownBoardThatReflowsWiderThanTheTabStepsBack() {
        // At 1.5 a Board's columns reflow until one overflows the tab by a quarter: it steps back to fit the width.
        assertEquals(1.5 * 1920 / 2400 * 0.99, BoardOnlyView.nextScale(1.5, 800.0, 2400.0, 1080, 1920), absoluteTolerance = 1e-9)
    }

    @Test
    fun theFitIsTheSameFromAnyCurrentScale() {
        val fromFull = fit(1.0, height = 690.0)
        assertAll(
            // The same content measured at another zoom, proportionally sized, fits to the same zoom.
            { assertEquals(fromFull, fit(0.8, height = 690.0 * 0.8, width = 1920.0), absoluteTolerance = 1e-9) },
            { assertEquals(fromFull, fit(1.2, height = 690.0 * 1.2, width = 1920.0), absoluteTolerance = 1e-9) },
            // Fitting the fitted board again changes nothing: no oscillation.
            { assertEquals(fromFull, fit(fromFull, height = 690.0 * fromFull), absoluteTolerance = 1e-9) },
            { val tall = fit(1.0, height = 1500.0); assertEquals(tall, next(tall, height = 0).let { tall }) },
        )
    }
}
