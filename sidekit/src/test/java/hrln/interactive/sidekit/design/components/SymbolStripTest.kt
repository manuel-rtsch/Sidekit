package hrln.interactive.sidekit.design.components

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.input.KeyboardType
import androidx.test.ext.junit.runners.AndroidJUnit4
import hrln.interactive.sidekit.design.action.SideAction
import hrln.interactive.sidekit.design.canvas.SidekitCanvas
import hrln.interactive.sidekit.design.input.Keypad
import hrln.interactive.sidekit.design.input.KeypadModule
import hrln.interactive.sidekit.design.input.QwertyLayout
import hrln.interactive.sidekit.design.input.T9Words
import hrln.interactive.sidekit.design.theme.SidekitTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * What a field's symbol ring looks like. `*` used to insert a character nobody could see the list
 * of: the ring is now the typing strip's own content while a symbol is undecided, so the same
 * press that types `:` also says what else this field offers.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class SymbolStripTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var keypad: Keypad

    @Test
    fun `a star press shows the field's ring beside the mode button`() {
        showField(KeyboardType.Uri)
        compose.onNodeWithContentDescription("Input mode Abc").assertExists()

        pressStar()

        // The URL ring leads with the two characters a server address cannot do without.
        compose.onNodeWithContentDescription("Symbol :").assertExists()
        compose.onNodeWithContentDescription("Symbol /").assertExists()
        // The mode button is still the first slot and still means Abc / 123: one press of `*` must
        // not turn the way to digits into a way to commit a colon.
        compose.onNodeWithContentDescription("Input mode Abc").assertExists()
        compose.onNodeWithContentDescription("Symbol .").assertDoesNotExist()
    }

    @Test
    fun `the ring's window slides with the selection`() {
        showField(KeyboardType.Uri)
        pressStar()

        pressStar()

        // `:` is in the text, `/` is the one the accent is on, and `.` has come into view.
        compose.onNodeWithContentDescription("Symbol /").assertExists()
        compose.onNodeWithContentDescription("Symbol .").assertExists()
        compose.onNodeWithContentDescription("Symbol :").assertDoesNotExist()
        compose.onNodeWithContentDescription("Input mode Abc").assertExists()
    }

    @Test
    fun `the mode button still switches to 123 while a symbol is cycling`() {
        showField(KeyboardType.Uri)
        pressStar()

        compose.onNodeWithContentDescription("Input mode Abc").performClick()
        compose.waitForIdle()

        // The ring settled with the symbol it showed, and the button now means digits.
        compose.onNodeWithContentDescription("Input mode 123").assertExists()
        compose.onNodeWithContentDescription("Symbol :").assertDoesNotExist()
    }

    @Test
    fun `a search field shows its own ring, not the url one`() {
        showField(KeyboardType.Text)

        pressStar()

        compose.onNodeWithContentDescription("Symbol *").assertExists()
        compose.onNodeWithContentDescription("Symbol :").assertDoesNotExist()
    }

    @Test
    fun `a symbol tapped in the strip is typed and the strip goes back`() {
        showField(KeyboardType.Uri)
        pressStar()

        compose.onNodeWithContentDescription("Symbol /").performClick()
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Input mode Abc").assertExists()
        compose.onNodeWithContentDescription("Symbol /").assertDoesNotExist()
    }

    @Test
    fun `the mini qwerty's sym key shows the same ring`() {
        showField(KeyboardType.Uri, KeypadModule.Qwerty)

        press(QwertyLayout.SYM)

        // SYM used to take eight presses to reach a colon; it is the first entry of an address.
        compose.onNodeWithContentDescription("Symbol :").assertExists()
    }

    @Test
    fun `a new key settles the symbol and puts the strip back`() {
        showField(KeyboardType.Uri)
        pressStar()
        compose.onNodeWithContentDescription("Symbol :").assertExists()

        press(KeyEvent.KEYCODE_2)

        // The tap settled with the symbol it last showed; the strip is the field's toolbar again.
        compose.onNodeWithContentDescription("Input mode Abc").assertExists()
        compose.onNodeWithContentDescription("Symbol :").assertDoesNotExist()
    }

    private fun pressStar() = press(KeyEvent.KEYCODE_STAR)

    private fun press(code: Int) {
        val at = SystemClock.uptimeMillis()
        compose.runOnIdle {
            keypad.dispatch(KeyEvent(at, at, KeyEvent.ACTION_DOWN, code, 0))
            keypad.dispatch(KeyEvent(at, at, KeyEvent.ACTION_UP, code, 0))
        }
        compose.waitForIdle()
    }

    private fun showField(type: KeyboardType, module: KeypadModule = KeypadModule.T9) {
        compose.setContent {
            keypad = remember(module) { Keypad.forTesting(scope, T9Words.parse("hello\nhelp"), module) }
            SidekitCanvas(keypad = keypad) {
                SidekitTheme {
                    SidekitScaffold(
                        title = "Sign in",
                        actions = listOf(SideAction("continue", "Continue") {})
                    ) {
                        SidekitTextField(
                            TextFieldState(),
                            label = "Server",
                            modifier = Modifier.fillMaxWidth(),
                            autoFocus = true,
                            singleLine = true,
                            focusOnKeypad = true,
                            keyboardType = type
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }
}
