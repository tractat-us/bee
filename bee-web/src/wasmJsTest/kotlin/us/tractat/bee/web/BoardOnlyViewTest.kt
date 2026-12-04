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

    @Test
    fun aBoardThatFitsKeepsItsSize() {
        assertEquals(1.0, BoardOnlyView.nextScale(1.0, contentHeight = 720, viewHeight = 720))
    }

    @Test
    fun aTallBoardShrinksInProportionButNeverPastTheFloor() {
        val twiceTheTab = BoardOnlyView.nextScale(1.0, contentHeight = 1440, viewHeight = 720)
        assertAll(
            { assertTrue(twiceTheTab < 0.5 + 0.001 && twiceTheTab >= BoardOnlyView.FLOOR, "$twiceTheTab") },
            { assertEquals(BoardOnlyView.FLOOR, BoardOnlyView.nextScale(1.0, contentHeight = 7200, viewHeight = 720)) },
            { assertEquals(BoardOnlyView.FLOOR, BoardOnlyView.nextScale(BoardOnlyView.FLOOR, contentHeight = 7200, viewHeight = 720)) },
        )
    }

    @Test
    fun aTallBoardAboveTheFloorShrinksInProportion() {
        // 720 / 1000, less the 1% margin: 0.72 × 0.99.
        val next = BoardOnlyView.nextScale(1.0, contentHeight = 1000, viewHeight = 720)
        assertEquals(0.7128, next, absoluteTolerance = 1e-9)
    }

    @Test
    fun aSlightOverflowStillShrinksBySomething() {
        val next = BoardOnlyView.nextScale(1.0, contentHeight = 721, viewHeight = 720)
        assertTrue(next <= 0.99, "$next")
    }
}
