package hrln.interactive.sidekit.design.action

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The bar height decision, independent of the canvas: touch and an opt-out always get the tall
 * bar; only an adaptive keypad may use the short one, and a wrapped label takes it back up.
 */
class ActionBarHeightTest {
    @Test fun touchIsAlwaysTall() {
        assertEquals(ActionBarHeightTouch, actionBarTarget(touch = true, adaptive = true, needsRoom = false))
    }

    @Test fun anAdaptiveKeypadUsesTheShortBar() {
        assertEquals(ActionBarHeightKeypad, actionBarTarget(touch = false, adaptive = true, needsRoom = false))
    }

    @Test fun aWrappedLabelGrowsTheKeypadBarBack() {
        assertEquals(ActionBarHeightTouch, actionBarTarget(touch = false, adaptive = true, needsRoom = true))
    }

    @Test fun anOptOutKeepsTheTallBarOnAKeypad() {
        assertEquals(ActionBarHeightTouch, actionBarTarget(touch = false, adaptive = false, needsRoom = false))
        // With adaptivity off the bar is tall whether or not a label wraps.
        assertEquals(ActionBarHeightTouch, actionBarTarget(touch = false, adaptive = false, needsRoom = true))
    }
}
