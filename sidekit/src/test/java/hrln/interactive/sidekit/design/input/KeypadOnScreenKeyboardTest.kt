package hrln.interactive.sidekit.design.input

import android.view.KeyEvent
import androidx.compose.ui.focus.FocusRequester
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private class TouchBuffer : T9Buffer {
    var value = ""
    override val text: CharSequence get() = value
    override val selectionStart get() = value.length
    override val selectionEnd get() = value.length
    override fun replace(start: Int, end: Int, text: String, selectStart: Int, selectEnd: Int) {
        value = value.substring(0, start) + text + value.substring(end)
    }
}

/**
 * Tapping a field opens the on-screen keyboard even on a keypad that types. From then on the
 * keypad's keys are that keyboard's: a digit must arrive in the field as the digit, not as T9's
 * punctuation, and a press must not take focus back to the field behind the keyboard's bar.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class KeypadOnScreenKeyboardTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun keypad(module: KeypadModule = KeypadModule.T9) = Keypad.forTesting(scope, T9Words.parse("hello"), module)

    private fun down(code: Int, at: Long = 1_000) = KeyEvent(at, at, KeyEvent.ACTION_DOWN, code, 0)
    private fun up(code: Int, at: Long = 1_000) = KeyEvent(at, at, KeyEvent.ACTION_UP, code, 0)

    @Test
    fun `a digit reaches the field instead of going through T9`() {
        val keypad = keypad()
        val buffer = TouchBuffer()
        keypad.session = T9Session(keypad, buffer, scope)
        keypad.onScreenKeyboard = true

        assertFalse(keypad.dispatch(down(KeyEvent.KEYCODE_1)))
        assertFalse(keypad.dispatch(up(KeyEvent.KEYCODE_1)))
        // T9 would have typed "." for 1; nothing was typed here, the platform delivers the key.
        assertEquals("", buffer.value)
    }

    @Test
    fun `a press does not take focus back to the field behind the bar`() {
        val keypad = keypad()
        var activations = 0
        keypad.registerFallback(FocusRequester()) { activations++ }
        keypad.onScreenKeyboard = true

        assertFalse(keypad.dispatch(down(KeyEvent.KEYCODE_3)))
        assertEquals(0, activations)
    }

    @Test
    fun `the mini qwerty cross types its letters instead of navigating`() {
        val keypad = keypad(KeypadModule.Qwerty)
        keypad.onScreenKeyboard = true

        val event = keypad.translateForUi(down(KeyEvent.KEYCODE_T))
        assertEquals(KeyEvent.KEYCODE_T, event?.keyCode)
    }

    @Test
    fun `a held key keeps its tap while the keyboard is up`() {
        val keypad = keypad()
        keypad.onScreenKeyboard = true

        assertNull(keypad.holdAction(KeyEvent.KEYCODE_ENTER, down(KeyEvent.KEYCODE_ENTER)))
    }

    @Test
    fun `keys in the action bar are left to the bar while the field keeps the session`() {
        val keypad = keypad()
        val buffer = TouchBuffer()
        keypad.session = T9Session(keypad, buffer, scope)
        keypad.typingStripFocused = true

        // The strip's buttons are the field's own controls: OK must press the focused button and
        // the arrows must move between buttons instead of typing into the field behind them.
        assertFalse(keypad.dispatch(down(KeyEvent.KEYCODE_2)))
        assertFalse(keypad.dispatch(up(KeyEvent.KEYCODE_2)))
        assertFalse(keypad.dispatch(down(KeyEvent.KEYCODE_ENTER)))
        assertEquals("", buffer.value)
    }

    @Test
    fun `the mini qwerty cross navigates the bar even though the field keeps the session`() {
        val keypad = keypad(KeypadModule.Qwerty)
        keypad.session = T9Session(keypad, TouchBuffer(), scope)
        keypad.typingStripFocused = true

        val event = keypad.translateForUi(down(KeyEvent.KEYCODE_T))
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, event?.keyCode)
    }

    @Test
    fun `with the keyboard down the keypad types again`() {
        val keypad = keypad()
        val buffer = TouchBuffer()
        keypad.session = T9Session(keypad, buffer, scope)
        keypad.onScreenKeyboard = false

        assertTrue(keypad.dispatch(down(KeyEvent.KEYCODE_2)))
        assertTrue(keypad.dispatch(up(KeyEvent.KEYCODE_2)))
        assertEquals("A", buffer.value)
    }
}
