package hrln.interactive.sidekit.design.input

import android.view.KeyEvent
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

private class SessionBuffer : T9Buffer {
    var value = ""
    override val text: CharSequence get() = value
    override val selectionStart get() = value.length
    override val selectionEnd get() = value.length
    override fun replace(start: Int, end: Int, text: String, selectStart: Int, selectEnd: Int) {
        value = value.substring(0, start) + text + value.substring(end)
    }
}

/** The mini QWERTY's rocker is its only way out of a field: a tap cycles, a hold leaves. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class T9SessionTest {
    private val words = T9Words.parse("hello\nhelp\nhell")
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun session(escaped: () -> Unit = {}): Pair<T9Session, Keypad> {
        val keypad = Keypad.forTesting(scope, words, KeypadModule.Qwerty)
        val buffer = SessionBuffer()
        // Start a word so the rocker has suggestions to cycle.
        keypad.engine.type("hel", buffer)
        assertTrue(keypad.engine.composing)
        return T9Session(keypad, buffer, scope, onEscape = escaped) to keypad
    }

    /**
     * A hold timer nobody fires but the test. The phone keypad sends no repeat events of its own, so
     * the hold cannot be tested by feeding repeats: it is the timer that has to be proven.
     */
    private class ManualScheduler : HoldToAct.Scheduler {
        private var action: (() -> Unit)? = null

        override fun schedule(delayMs: Long, action: () -> Unit): HoldToAct.Cancellable {
            this.action = action
            return HoldToAct.Cancellable { if (this.action === action) this.action = null }
        }

        /** The long-press time passing with the key still down. */
        fun passLongPress() {
            action?.invoke()
            action = null
        }
    }

    private fun down(code: Int, at: Long, repeat: Int = 0) = KeyEvent(at, at, KeyEvent.ACTION_DOWN, code, repeat)

    private fun up(code: Int, at: Long) = KeyEvent(at, at, KeyEvent.ACTION_UP, code, 0)

    @Test
    fun `a tap cycles suggestions and stays`() {
        var escapes = 0
        val (session, keypad) = session { escapes++ }
        val selected = keypad.engine.selected
        assertTrue(session.onKeyEvent(down(QwertyLayout.SUGGEST, 1_000)))
        assertEquals(selected + 1, keypad.engine.selected)
        assertEquals(0, escapes)
    }

    @Test
    fun `a hold finishes the word and asks to leave`() {
        var escapes = 0
        val (session, keypad) = session { escapes++ }
        val start = 1_000L
        session.onKeyEvent(down(QwertyLayout.SUGGEST, start))
        assertTrue(session.onKeyEvent(down(QwertyLayout.SUGGEST, start + keypad.longPressMs + 1, repeat = 2)))
        assertEquals(1, escapes)
        assertFalse(keypad.engine.composing)
        // The rest of the press cannot type or move the new focus.
        assertTrue(session.onKeyEvent(up(QwertyLayout.SUGGEST, start + keypad.longPressMs + 10)))
    }

    @Test
    fun `with nothing composing the tap is left to the field`() {
        val keypad = Keypad.forTesting(scope, words, KeypadModule.Qwerty)
        var escapes = 0
        val session = T9Session(keypad, SessionBuffer(), scope, onEscape = { escapes++ })
        assertFalse(session.onKeyEvent(down(QwertyLayout.SUGGEST, 1_000)))
        assertEquals(0, escapes)
    }

    @Test
    fun `a star tap types from the field's ring and the d-pad steps it`() {
        val keypad = Keypad.forTesting(scope, words, KeypadModule.T9)
        val buffer = SessionBuffer()
        val session = T9Session(keypad, buffer, scope, symbols = SymbolSet.Uri.ring(qwerty = false))

        session.onKeyEvent(down(KeyEvent.KEYCODE_STAR, 1_000))
        assertTrue(session.onKeyEvent(up(KeyEvent.KEYCODE_STAR, 1_000)))
        assertEquals(":", buffer.value)
        assertEquals(SymbolSet.Uri.ring(qwerty = false), keypad.engine.symbolRing)

        // Right steps the ring in place, so a symbol is one move away instead of one tap-count.
        assertTrue(session.onKeyEvent(down(KeyEvent.KEYCODE_DPAD_RIGHT, 1_100)))
        assertEquals("/", buffer.value)

        // OK takes what the ring shows and settles it; the word can carry on.
        assertTrue(session.onKeyEvent(down(KeyEvent.KEYCODE_ENTER, 1_200)))
        assertTrue(session.onKeyEvent(up(KeyEvent.KEYCODE_ENTER, 1_200)))
        assertEquals("/", buffer.value)
        assertNull(keypad.engine.symbolRing)
    }

    @Test
    fun `holding hash reaches digits and a second hash comes back`() {
        val keypad = Keypad.forTesting(scope, words, KeypadModule.T9)
        val buffer = SessionBuffer()
        val scheduler = ManualScheduler()
        val session = T9Session(keypad, buffer, scope, scheduler = scheduler)

        session.onKeyEvent(down(KeyEvent.KEYCODE_POUND, 1_000))
        assertEquals(T9Mode.MultiTap, keypad.engine.mode)
        scheduler.passLongPress()
        assertEquals(T9Mode.Numeric, keypad.engine.mode)

        // The release of a held key is that hold, not also a tap that cycles the case.
        session.onKeyEvent(up(KeyEvent.KEYCODE_POUND, 1_400))
        assertEquals(T9Mode.Numeric, keypad.engine.mode)

        session.onKeyEvent(down(KeyEvent.KEYCODE_4, 2_000))
        session.onKeyEvent(up(KeyEvent.KEYCODE_4, 2_000))
        assertEquals("4", buffer.value)

        // In digits `#` is the way back to letters, so the field is never stuck in 123.
        session.onKeyEvent(down(KeyEvent.KEYCODE_POUND, 3_000))
        session.onKeyEvent(up(KeyEvent.KEYCODE_POUND, 3_000))
        assertEquals(T9Mode.MultiTap, keypad.engine.mode)
    }

    @Test
    fun `holding a digit types the digit`() {
        val keypad = Keypad.forTesting(scope, words, KeypadModule.T9)
        val buffer = SessionBuffer()
        val scheduler = ManualScheduler()
        val session = T9Session(keypad, buffer, scope, scheduler = scheduler)

        session.onKeyEvent(down(KeyEvent.KEYCODE_2, 1_000))
        scheduler.passLongPress()
        assertEquals("2", buffer.value)

        // The release types nothing on top: one press, one character.
        session.onKeyEvent(up(KeyEvent.KEYCODE_2, 1_400))
        assertEquals("2", buffer.value)
    }

    @Test
    fun `releasing before the long press is a tap`() {
        val keypad = Keypad.forTesting(scope, words, KeypadModule.T9)
        val buffer = SessionBuffer()
        val scheduler = ManualScheduler()
        val session = T9Session(keypad, buffer, scope, scheduler = scheduler)

        session.onKeyEvent(down(KeyEvent.KEYCODE_POUND, 1_000))
        session.onKeyEvent(up(KeyEvent.KEYCODE_POUND, 1_100))
        scheduler.passLongPress()

        assertEquals(T9Mode.MultiTap, keypad.engine.mode)
        assertEquals(T9Case.Upper, keypad.engine.case)
    }

    @Test
    fun `the qwerty's case key holds its way to digits too`() {
        val keypad = Keypad.forTesting(scope, words, KeypadModule.Qwerty)
        val buffer = SessionBuffer()
        val scheduler = ManualScheduler()
        val session = T9Session(keypad, buffer, scope, scheduler = scheduler)

        session.onKeyEvent(down(QwertyLayout.CASE, 1_000))
        scheduler.passLongPress()

        assertEquals(T9Mode.Numeric, keypad.engine.mode)
        assertEquals("", buffer.value)
    }

    @Test
    fun `the qwerty's sym key steps the same ring`() {
        val keypad = Keypad.forTesting(scope, words, KeypadModule.Qwerty)
        val buffer = SessionBuffer()
        val session = T9Session(keypad, buffer, scope, symbols = SymbolSet.Uri.ring(qwerty = false))

        session.onKeyEvent(down(QwertyLayout.SYM, 1_000))
        assertTrue(session.onKeyEvent(up(QwertyLayout.SYM, 1_000)))
        assertEquals(":", buffer.value)
        session.onKeyEvent(down(QwertyLayout.SYM, 1_100))
        assertTrue(session.onKeyEvent(up(QwertyLayout.SYM, 1_100)))
        assertEquals("/", buffer.value)
    }
}
