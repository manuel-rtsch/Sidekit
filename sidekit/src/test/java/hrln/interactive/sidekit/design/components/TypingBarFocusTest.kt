package hrln.interactive.sidekit.design.components

import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import hrln.interactive.sidekit.design.action.SideAction
import hrln.interactive.sidekit.design.canvas.SidekitCanvas
import hrln.interactive.sidekit.design.input.Keypad
import hrln.interactive.sidekit.design.input.KeypadModule
import hrln.interactive.sidekit.design.input.T9Words
import hrln.interactive.sidekit.design.theme.SidekitTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The typing strip's own buttons sit in the action bar under the field. D-pad Down leaves a
 * single-line field for whatever is below it; while the field types, that must be the strip
 * (mode, dictation, Done) and not the screen's action bar the strip replaced.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class TypingBarFocusTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var keypad: Keypad

    @Test
    fun `down from the field lands on the typing strip's mode button`() {
        showForm()
        compose.onNodeWithText("Abc").assertExists()
        compose.onNode(hasSetTextAction()).assertIsFocused()

        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()

        // Without the strip staying published, the screen's own Sign in button would take focus.
        compose.onNodeWithContentDescription("Input mode Abc").assertIsFocused()
    }

    @Test
    fun `up from the strip gives the field back`() {
        showForm()
        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Input mode Abc").assertIsFocused()

        compose.onNodeWithContentDescription("Input mode Abc").performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()

        compose.onNode(hasSetTextAction()).assertIsFocused()
        compose.onNodeWithText("Abc").assertExists()
    }

    @Test
    fun `the mode button switches modes from the cursor`() {
        showForm()
        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Input mode Abc").performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()

        // The same slot now reads 123, and the cursor is still on it.
        compose.onNodeWithContentDescription("Input mode 123").assertIsFocused()
    }

    @Test
    fun `done in the strip puts the screen's bar back`() {
        showForm()
        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Input mode Abc").performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Done typing").assertIsFocused()

        compose.onNodeWithContentDescription("Done typing").performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Done typing").assertDoesNotExist()
        compose.onNodeWithText("Continue").assertExists()
    }

    @Test
    fun `typing after done brings the strip back`() {
        showForm()
        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Input mode Abc").performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Done typing").performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        compose.onNodeWithText("Continue").assertExists()

        val down = KeyEvent(1_000, 1_000, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_2, 0)
        val up = KeyEvent(1_000, 1_000, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_2, 0)
        compose.runOnIdle {
            keypad.dispatch(down)
            keypad.dispatch(up)
        }
        compose.waitForIdle()

        // The keys still belong to the field; typing reopens the strip over the screen's bar.
        compose.onNodeWithContentDescription("Input mode Abc").assertExists()
        compose.onNodeWithText("Continue").assertDoesNotExist()
    }

    @Test
    fun `down from a field goes to the strip, not the next field`() {
        showStackedForm()
        compose.onAllNodes(hasSetTextAction())[0].assertIsFocused()

        compose.onAllNodes(hasSetTextAction())[0].performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()

        // The strip is the field's own toolbar; spatial search would have picked Username.
        compose.onNodeWithContentDescription("Input mode Abc").assertIsFocused()
    }

    @Test
    fun `up from the strip returns to the field it belongs to`() {
        showStackedForm()
        compose.onAllNodes(hasSetTextAction())[0].performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Input mode Abc").assertIsFocused()

        compose.onNodeWithContentDescription("Input mode Abc").performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()

        // Not the nearest field above the bar (Password), the one the strip was showing for.
        compose.onAllNodes(hasSetTextAction())[0].assertIsFocused()
    }

    @Test
    fun `down in the strip keeps the strip`() {
        showStackedForm()
        compose.onAllNodes(hasSetTextAction())[0].performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Input mode Abc").assertIsFocused()

        compose.onNodeWithContentDescription("Input mode Abc").performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Input mode Abc").assertIsFocused()
    }

    @Test
    fun `enter moves on to the next field`() {
        showStackedForm()
        compose.onAllNodes(hasSetTextAction())[0].performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Input mode Abc").performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()

        compose.onAllNodes(hasSetTextAction())[0].performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()

        compose.onAllNodes(hasSetTextAction())[1].assertIsFocused()
    }

    @Test
    fun `with the strip closed down moves to the next field again`() {
        showStackedForm()
        compose.onAllNodes(hasSetTextAction())[0].performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Input mode Abc").performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Done typing").performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Done typing").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction())[0].assertIsFocused()

        compose.onAllNodes(hasSetTextAction())[0].performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()

        compose.onAllNodes(hasSetTextAction())[1].assertIsFocused()
    }

    /** The sign-in shape with several fields: the strip belongs to whichever one is typing. */
    private fun showStackedForm() {
        compose.setContent {
            keypad = remember { Keypad.forTesting(scope, T9Words.parse("hello\nhelp"), KeypadModule.T9) }
            SidekitCanvas(keypad = keypad) {
                SidekitTheme {
                    SidekitScaffold(
                        title = "Sign in",
                        actions = listOf(SideAction("continue", "Continue") {})
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FormRow("Server", keypad, autoFocus = true)
                            FormRow("Username", keypad)
                            FormRow("Password", keypad)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun FormRow(label: String, keypad: Keypad, autoFocus: Boolean = false) {
        val focusManager = LocalFocusManager.current
        SidekitTextField(
            TextFieldState(),
            label = label,
            modifier = Modifier.fillMaxWidth(),
            autoFocus = autoFocus,
            singleLine = true,
            focusOnKeypad = true,
            imeAction = ImeAction.Next,
            onNext = { focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Next) }
        )
    }

    /** The sign-in shape: a main field that types and a screen action the strip replaces. */
    private fun showForm() {
        compose.setContent {
            keypad = remember { Keypad.forTesting(scope, T9Words.parse("hello\nhelp"), KeypadModule.T9) }
            SidekitCanvas(keypad = keypad) {
                SidekitTheme {
                    SidekitScaffold(
                        title = "Sign in",
                        actions = listOf(SideAction("continue", "Continue") {})
                    ) {
                        SidekitTextField(
                            TextFieldState(),
                            label = "Server",
                            autoFocus = true,
                            singleLine = true,
                            focusOnKeypad = true
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }
}
