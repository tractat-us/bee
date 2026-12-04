package us.tractat.bee.web

import us.tractat.bee.web.BoardOnlyView.KeyAction
import us.tractat.bee.web.BoardOnlyView.Occasion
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

    /** [BoardOnlyView.fitScale] in a 1920×1080 tab, for content measured at full size, as wide as the tab. */
    private fun fit(height: Double, width: Double = 1920.0) =
        BoardOnlyView.fitScale(height, width, viewHeight = 1080, viewWidth = 1920)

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
    fun aShortBoardGrowsToTheTargetShareOfTheTabUpToTheCeiling() {
        assertAll(
            // A tab that ends 690px down a 1080px tab grows until it fills 92% of it.
            { assertEquals(1080.0 / 690 * BoardOnlyView.TARGET, fit(height = 690.0), absoluteTolerance = 1e-9) },
            { assertEquals(BoardOnlyView.CEILING, fit(height = 300.0)) },
        )
    }

    @Test
    fun aBoardThatFitsAtFullSizeIsNeverMadeSmaller() {
        // 1050px fits a 1080px tab; 92% of the tab would be a shade under full size.
        assertEquals(1.0, fit(height = 1050.0))
    }

    @Test
    fun aTallBoardShrinksToTheTargetShareButNeverPastTheFloor() {
        assertAll(
            { assertEquals(1080.0 / 1500 * BoardOnlyView.TARGET, fit(height = 1500.0), absoluteTolerance = 1e-9) },
            { assertEquals(BoardOnlyView.FLOOR, fit(height = 4000.0)) },
        )
    }

    @Test
    fun aBoardWiderThanTheTabShrinksToItsWidth() {
        // As tall as half the tab, so height alone would grow it; 2400px wide binds it: 1920 / 2400 × 0.99.
        assertAll(
            { assertEquals(0.792, fit(height = 540.0, width = 2400.0), absoluteTolerance = 1e-9) },
            { assertEquals(0.792, next(1.0, height = 360, width = 1600), absoluteTolerance = 1e-9) },
        )
    }

    private fun decide(occasion: Occasion, current: Double, fitted: Double, overflows: Boolean = false) =
        BoardOnlyView.decide(occasion, current, fitted, overflows)

    @Test
    fun aRefitGrowsOrShrinksToTheFit() {
        assertAll(
            { assertEquals(1.6, decide(Occasion.Refit, current = 1.0, fitted = 1.6)) },
            { assertEquals(0.7, decide(Occasion.Refit, current = 1.6, fitted = 0.7)) },
        )
    }

    @Test
    fun aRefitWithinThreePercentHoldsTheZoom() {
        assertAll(
            { assertEquals(1.6, decide(Occasion.Refit, current = 1.6, fitted = 1.62)) },
            { assertEquals(1.6, decide(Occasion.Refit, current = 1.6, fitted = 1.57)) },
            { assertEquals(1.7, decide(Occasion.Refit, current = 1.6, fitted = 1.7)) },
        )
    }

    @Test
    fun aContentChangeNeverGrowsTheBoard() {
        assertAll(
            // A card dropped, or a Sketch reporting a shorter height: the board would fit larger.
            { assertEquals(1.2, decide(Occasion.Content, current = 1.2, fitted = 1.8)) },
            { assertEquals(1.2, decide(Occasion.Content, current = 1.2, fitted = 1.0)) },
        )
    }

    @Test
    fun aBoardThatOverflowsShrinksOnAnyOccasionHoweverLittle() {
        assertAll(
            { assertEquals(1.1, decide(Occasion.Content, current = 1.6, fitted = 1.1, overflows = true)) },
            { assertEquals(1.59, decide(Occasion.Content, current = 1.6, fitted = 1.59, overflows = true)) },
            { assertEquals(1.59, decide(Occasion.Refit, current = 1.6, fitted = 1.59, overflows = true)) },
            // At the floor a board still overflowing stays there: overflow never grows it.
            { assertEquals(BoardOnlyView.FLOOR, decide(Occasion.Content, current = BoardOnlyView.FLOOR, fitted = 0.7, overflows = true)) },
        )
    }

    @Test
    fun aGrownBoardThatReflowsWiderThanTheTabStepsBack() {
        // At 1.5 a Board's columns reflow until one overflows the tab by a quarter: it steps back to fit the width.
        assertEquals(1.5 * 1920 / 2400 * 0.99, BoardOnlyView.nextScale(1.5, 800.0, 2400.0, 1080, 1920), absoluteTolerance = 1e-9)
    }
}
