package hrln.interactive.sidekit.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import hrln.interactive.sidekit.design.action.ActionBarHeightKeypad
import hrln.interactive.sidekit.design.action.ActionBarHeightTouch
import hrln.interactive.sidekit.design.action.ChromeState
import hrln.interactive.sidekit.design.action.LocalActionBarHeight
import hrln.interactive.sidekit.design.action.LocalTouchMode
import hrln.interactive.sidekit.design.action.SideAction
import hrln.interactive.sidekit.design.canvas.SidekitCanvas
import hrln.interactive.sidekit.design.components.SidekitScaffold
import hrln.interactive.sidekit.design.theme.SidekitTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Options bar outranks the input mode. Focusing its first button takes the window out of touch
 * mode, so a touch that opened it would otherwise shrink the bar under the finger that pressed it.
 */
@RunWith(AndroidJUnit4::class)
class ActionBarHeightCanvasTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theOptionsBarTakesTheTallHeightInKeypadMode() {
        val chrome = ChromeState()
        var height: Dp = 0.dp
        compose.setContent {
            SidekitTheme {
                CompositionLocalProvider(LocalTouchMode provides false) {
                    SidekitCanvas(chrome = chrome) {
                        SidekitScaffold(
                            title = "Options",
                            actions = listOf(SideAction("a", "Undo") {}),
                            options = listOf(SideAction("o", "Play next") {})
                        ) {
                            height = LocalActionBarHeight.current
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(ActionBarHeightKeypad, height)

        compose.runOnIdle { chrome.toggleOptions() }
        compose.waitForIdle()
        assertTrue("the open options bar should be tall, was $height", height > ActionBarHeightKeypad + 10.dp)
        assertEquals(ActionBarHeightTouch, height)

        // Closing it returns to the short keypad bar.
        compose.runOnIdle { chrome.closeOptions() }
        compose.waitForIdle()
        assertEquals(ActionBarHeightKeypad, height)
    }
}
