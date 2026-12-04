package hrln.interactive.sidekit.design.input

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** [T9Buffer] over a Compose [TextFieldState]: each engine edit is one atomic text edit. */
internal class TextFieldT9Buffer(private val state: TextFieldState) : T9Buffer {
    override val text: CharSequence get() = state.text
    override val selectionStart: Int get() = state.selection.min
    override val selectionEnd: Int get() = state.selection.max

    override fun replace(start: Int, end: Int, text: String, selectStart: Int, selectEnd: Int) {
        state.edit {
            val len = length
            val s = start.coerceIn(0, len)
            val e = end.coerceIn(s, len)
            replace(s, e, text)
            val newLen = length
            selection = TextRange(selectStart.coerceIn(0, newLen), selectEnd.coerceIn(0, newLen))
        }
    }
}

/**
 * Turns keypad [KeyEvent]s for one focused text field into [T9Engine] calls.
 *
 * Digits act on release so a long press can type the digit itself instead (as on a Nokia);
 * delete acts on press and repeats while held. While a word has suggestions, D-pad left / right
 * move between them and OK takes one.
 *
 * [onEscape] is called when the keypad has no other way out of the field: the mini QWERTY's
 * suggestion rocker, held down. The field decides where focus goes; the session only settles the
 * word first.
 *
 * [symbols] is the field's symbol ring ([SymbolSet]): what a tap of `*` / SYM steps through. The
 * field owns the choice, because only it knows whether it holds a search term or a server
 * address; the session only types from whatever ring it was given.
 */
internal class T9Session(
    private val keypad: Keypad,
    val buffer: T9Buffer,
    private val scope: CoroutineScope,
    private val onEscape: () -> Unit = {},
    /** A key that types (not navigation or the suggestion rocker) is about to reach the buffer. */
    private val onTyping: () -> Unit = {},
    /** The field's symbol ring; a field resets it when its keyboard type is applied. */
    var symbols: String = T9Engine.SYMBOLS,
    /** Where a hold's timer runs; a test hands in its own so a hold can be fired by hand. */
    private val scheduler: HoldToAct.Scheduler = HoldToAct.coroutineScheduler(scope)
) {
    private val engine get() = keypad.engine
    private var downKey: T9Key? = null
    private var longFired = false
    private var tickJob: Job? = null
    private var hold: HoldToAct.Cancellable? = null
    private var acceptedOk = false
    private var downCode = -1
    private var suggestDownAt = -1L
    private var suggestedOut = false

    fun onKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // A symbol still cycling is the nearest choice on screen: left / right step the
                // ring the strip is showing, so a symbol can be chosen without counting taps.
                if (engine.symbolRing != null) {
                    if (down) {
                        engine.moveSymbol(if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1, buffer, event.eventTime)
                        scheduleTick()
                    }
                    return true
                }
                // While a word has suggestions, left / right pick among them (no touch needed).
                if (engine.composing) {
                    if (down) engine.moveSelection(if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                    return true
                }
                if (down) engine.finish(buffer)
                return false
            }

            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_BACK
            -> {
                // Settle the word, then let the field move the cursor / the screen go back.
                if (down) engine.finish(buffer)
                return false
            }
        }
        if (handleOk(event)) return true
        if (QwertyLayout.handles(event.keyCode)) {
            if (event.keyCode != QwertyLayout.SUGGEST) onTyping()
            return qwerty(event)
        }
        val key = keyFor(event.keyCode) ?: return false
        onTyping()
        val now = event.eventTime
        if (key == T9Key.Delete || key == T9Key.Enter) {
            if (event.action == KeyEvent.ACTION_DOWN && (key == T9Key.Delete || event.repeatCount == 0)) {
                engine.key(key, buffer, now, symbols = symbols)
            }
            return true
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                downKey = key
                longFired = false
                armHold { fireHold(key) }
            } else if (downKey == key && !longFired && event.eventTime - event.downTime >= keypad.longPressMs) {
                fireHold(key)
            }

            KeyEvent.ACTION_UP -> {
                cancelHold()
                if (downKey == key && !longFired) {
                    engine.key(key, buffer, now, symbols = symbols)
                    scheduleTick()
                }
                downKey = null
            }
        }
        return true
    }

    /**
     * OK takes the highlighted suggestion; the rest of that press (repeats, release) is consumed.
     * Returns false when OK should do its usual job (no suggestions, or the suggestion is just
     * what's typed).
     */
    fun handleOk(event: KeyEvent): Boolean {
        if (!isOk(event.keyCode)) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down && event.repeatCount == 0 && engine.symbolRing != null) {
            // OK takes the symbol the ring is on: the same "take what is highlighted" rule as a
            // suggestion, so a ring that scrolled with * or the D-pad commits in one press.
            acceptedOk = true
            engine.pickSymbol(engine.symbolRingIndex, buffer)
            return true
        }
        if (down && event.repeatCount == 0 && engine.composing) {
            acceptedOk = engine.acceptSelected(buffer)
            return acceptedOk
        }
        if (acceptedOk) {
            if (!down) acceptedOk = false
            return true
        }
        return false
    }

    /**
     * The mini QWERTY. Keys act on release, like T9 digits, so a long press can type the printed
     * digit or symbol instead. The up / down rocker ([QwertyLayout.SUGGEST]) steps through
     * suggestions (there is no D-pad), and holding it leaves the field: the rocker is the only
     * direction key on the module, and while a field owns the keys the T / D / B / J cross types
     * letters, so a hold is what keeps typing from becoming a cage.
     */
    private fun qwerty(event: KeyEvent): Boolean {
        val code = event.keyCode
        val now = event.eventTime
        if (code == QwertyLayout.SUGGEST) return suggest(event, now)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                downCode = code
                longFired = false
                armHold { fireQwertyHold(code) }
            } else if (downCode == code && !longFired && now - event.downTime >= keypad.longPressMs) {
                fireQwertyHold(code)
            }

            KeyEvent.ACTION_UP -> {
                cancelHold()
                if (downCode == code && !longFired) {
                    when (code) {
                        QwertyLayout.CASE -> engine.key(T9Key.Pound, buffer, now)

                        QwertyLayout.SYM -> engine.tap(SYM_ID, symbols, buffer, now)

                        KeyEvent.KEYCODE_SPACE -> engine.type(if (engine.mode == T9Mode.Numeric) "0" else " ", buffer)

                        else -> if (engine.mode == T9Mode.Numeric) {
                            QwertyLayout.printed[code]?.let { engine.type(it, buffer) }
                        } else {
                            QwertyLayout.letters[code]?.let { engine.tap(code, it, buffer, now) }
                        }
                    }
                    scheduleTick()
                }
                downCode = -1
            }
        }
        return true
    }

    /**
     * The QWERTY suggestion rocker. A tap cycles completions while a word is being composed; with
     * nothing to complete it is left to the field, which leaves on it. A hold finishes the word and
     * asks the field to leave. The rest of that press is swallowed so focus cannot bounce back.
     */
    private fun suggest(event: KeyEvent, now: Long): Boolean {
        if (suggestedOut) {
            if (event.action == KeyEvent.ACTION_UP) {
                suggestedOut = false
                suggestDownAt = -1
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_UP) {
            cancelHold()
            suggestDownAt = -1
            return engine.composing
        }
        if (event.repeatCount == 0) {
            suggestDownAt = event.eventTime
            armHold { fireSuggestHold() }
            if (engine.composing) engine.moveSelection(1)
            return engine.composing
        }
        if (engine.composing && suggestDownAt >= 0 && now - suggestDownAt >= keypad.longPressMs) {
            fireSuggestHold()
            return true
        }
        if (engine.composing) engine.moveSelection(1)
        return engine.composing
    }

    fun pick(index: Int) = engine.pick(index, buffer)

    /** Takes ring entry [index] from the typing strip and settles the symbol. */
    fun pickSymbol(index: Int) = engine.pickSymbol(index, buffer)

    fun finish() {
        tickJob?.cancel()
        cancelHold()
        engine.finish(buffer)
    }

    /**
     * Runs a key's hold once it has been down for the module's long-press time.
     *
     * The platform's key repeat is not what a hold can be built on: the Sidephone's key device
     * reports `HandlesKeyRepeat: false`, so holding `#` delivered a single press and only cycled the
     * case — there was no way from letters to digits on a phone keypad, and no printed digit under a
     * held digit key. The timer is the same rule the chrome keys already follow ([HoldToAct]); a
     * repeat, where a device does send one, finds [longFired] already set and does nothing.
     */
    private fun armHold(action: () -> Unit) {
        hold?.cancel()
        hold = scheduler.schedule(keypad.longPressMs, action)
    }

    private fun cancelHold() {
        hold?.cancel()
        hold = null
    }

    private fun fireHold(key: T9Key) {
        if (downKey != key || longFired) return
        longFired = true
        cancelHold()
        engine.key(key, buffer, SystemClock.uptimeMillis(), long = true, symbols = symbols)
    }

    private fun fireQwertyHold(code: Int) {
        if (downCode != code || longFired) return
        longFired = true
        cancelHold()
        when (code) {
            QwertyLayout.CASE -> engine.key(T9Key.Pound, buffer, SystemClock.uptimeMillis(), long = true, symbols = symbols)
            else -> QwertyLayout.printed[code]?.let { engine.type(it, buffer) }
        }
    }

    /** A held suggestion rocker finishes the word and leaves the field. */
    private fun fireSuggestHold() {
        if (suggestDownAt < 0 || suggestedOut || !engine.composing) return
        cancelHold()
        finish()
        suggestedOut = true
        onEscape()
    }

    fun setMode(mode: T9Mode) = engine.setMode(mode, buffer)

    /** Settles a multi-tap letter when its key hasn't been pressed again in time. */
    private fun scheduleTick() {
        val deadline = engine.pendingTapDeadline
        tickJob?.cancel()
        if (deadline < 0) return
        tickJob = scope.launch {
            delay((deadline - SystemClock.uptimeMillis()).coerceAtLeast(0))
            engine.tick(buffer, SystemClock.uptimeMillis())
        }
    }

    private companion object {
        const val SYM_ID = 200
    }

    private fun isOk(code: Int) = code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER ||
        code == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun keyFor(code: Int): T9Key? = when (code) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> T9Key.entries[code - KeyEvent.KEYCODE_0]
        KeyEvent.KEYCODE_STAR -> T9Key.Star
        KeyEvent.KEYCODE_POUND -> T9Key.Pound
        KeyEvent.KEYCODE_DEL -> T9Key.Delete
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> T9Key.Enter
        else -> null
    }
}
