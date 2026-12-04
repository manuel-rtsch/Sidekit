package hrln.interactive.sidekit.design.input

import android.content.Context
import android.view.KeyEvent
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import hrln.interactive.sidekit.design.R
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Sidephone's swappable keypad modules. [label] is the English name, kept for callers that
 * still show it; [labelRes] (through [label] with a Context, or [displayLabel]) is the name in the
 * app language.
 */
enum class KeypadModule(val label: String, @StringRes val labelRes: Int, val typesOnKeypad: Boolean) {
    /** Phone keypad with D-pad, OK and call keys. */
    T9("T9", R.string.sk_sidekit_keypad_t9, true),

    /** Two letters per key, 20 keys. */
    Qwerty("Mini QWERTY", R.string.sk_sidekit_keypad_qwerty, true),

    /** Ring of eight keys with a centre button. */
    Sundial("Sundial", R.string.sk_sidekit_keypad_sundial, false),

    /** D-pad, A / B / X / Y and a shoulder key. */
    GamePad("Game controller", R.string.sk_sidekit_keypad_gamepad, false);

    /** The module's name in the app language. */
    fun label(context: Context): String = context.getString(labelRes)

    /** The module's name in the app language. */
    @Composable
    @ReadOnlyComposable
    fun displayLabel(): String = stringResource(labelRes)
}

/**
 * The Sidephone's swappable keypad, as seen by text input.
 *
 * The attached [module] is inferred from the keys it sends (see [observe]) and remembered across
 * restarts. Modules with letters ([KeypadModule.typesOnKeypad]: T9, mini QWERTY) never open the
 * virtual keyboard: their presses are typed by the shared [engine] with multi-tap, and its word
 * completions take over the action bar. The Sundial and game controller have no letters, so text
 * fields open the virtual keyboard as usual.
 *
 * A custom mapping ([mapper], Settings > Keypad mapping) can stand in for detection: it fixes the
 * module and rewrites the keys of keypads SideKit doesn't recognise (or keys the user moved) into
 * the module's own, so everything below sees the keys it expects. See [translate].
 */
@Stable
class Keypad internal constructor(
    private val preferences: KeypadPreferences?,
    private val userWordsFile: File?,
    private val scope: CoroutineScope,
    private val loadWords: (suspend () -> T9Words)?,
    initialModule: KeypadModule,
    val longPressMs: Long = KeypadTiming.LONG_PRESS_MS,
    /** Custom key mapping (off unless the user turns it on in Settings). */
    val mapper: KeyMapper = KeyMapper.forTesting()
) {
    private var detected: KeypadModule by mutableStateOf(initialModule)

    /** The module the user chose in a UI, which detection defers to while the hardware is the same. */
    private var chosen: KeypadModule? = null

    /** The module detection last named. A choice is only dropped when detection names another. */
    private var lastDetected: KeypadModule? = null

    /** The attached module: the custom mapping's when one is on, else the detected one. */
    val module: KeypadModule get() = mapper.customModule ?: detected

    /** True when text is typed on the keypad itself, so the virtual keyboard never opens. */
    val typing: Boolean get() = module.typesOnKeypad

    /**
     * True while a [SidekitTextField][hrln.interactive.sidekit.design.components.SidekitTextField]
     * owns the keypad. Keys with a custom extra action (a Delete key that focuses the action bar,
     * say) leave the key alone in that state, exactly as [holdAction] does. It is also the state
     * in which [translateForUi] stops applying the keypad's navigation defaults.
     */
    val textFocused: Boolean get() = session != null

    /**
     * True while the on-screen keyboard is showing. Tapping a field with the pointer opens it even
     * on a keypad that types, and then the keys belong to the touch keyboard: they go into the
     * field one character at a time, as sent, instead of through T9. The keypad also leaves focus
     * and navigation alone, so a press can neither take focus from the keyboard's bar nor start
     * typing on its own.
     *
     * Set by the canvas from the IME's visibility; while it is up [dispatch], [translateForUi] and
     * [holdAction] all stand down.
     */
    var onScreenKeyboard: Boolean by mutableStateOf(false)
        internal set

    /**
     * True while the cursor is in a field's typing strip (the action bar showing that field's mode,
     * dictation and Done buttons). The field keeps [session] alive behind the strip; the keys
     * belong to its buttons then, and [dispatch] leaves them to the platform so they move the
     * cursor and press the focused button instead of typing into the field. Navigation defaults
     * apply as they do outside a field, so the mini QWERTY's cross can drive the strip too.
     *
     * Set by the canvas while the action bar has focus and is showing a strip rather than the
     * screen's own actions.
     */
    var typingStripFocused: Boolean by mutableStateOf(false)
        internal set

    @Volatile private var words: T9Words = T9Words.Empty
    private var wordsJob: Job? = null
    private val userWords = T9UserWords()
    private var saveJob: Job? = null

    /** One engine for the whole system, so mode and case carry across text fields. */
    val engine = T9Engine({ words }, userWords, onLearn = ::scheduleSave)

    /** The focused T9-capable field, if any. */
    internal var session: T9Session? = null
    private data class TypingTarget(val focus: FocusRequester, val activate: () -> Unit)
    private val fallbacks = ArrayList<TypingTarget>()

    init {
        if (typing) loadResources()
    }

    fun useModule(next: KeypadModule) {
        if (detected == next) return
        if (module != (mapper.customModule ?: next)) session?.finish()
        detected = next
        preferences?.writeModule(next)
        if (typing) loadResources()
    }

    /**
     * Turns the custom mapping on for [custom] (detection pauses, and that module's profile
     * applies), or off with null (back to automatic detection and the keys as they arrive).
     */
    fun useCustomMapping(custom: KeypadModule?) {
        if (mapper.customModule == custom) return
        session?.finish()
        mapper.setCustom(custom)
        if (typing) loadResources()
    }

    /**
     * Applies the custom mapping to a key event as it arrives (see [KeyMapper.translate]). Every
     * place that receives raw keys calls this first and works with what it returns; null means the
     * press is being captured and must be dropped. This is the raw / custom-only path: typing keys
     * and projection stay untouched, so games and text fields see the keypad exactly as sent.
     */
    fun translate(event: KeyEvent): KeyEvent? = mapper.translate(event)

    /**
     * Translation for Sidekit's own screens ([NavControls]). The custom mapping (if any) applies
     * first and always wins, so a learned key keeps its bound meaning. Defaults apply too, but only
     * while the module is auto-detected and no text field owns the keys: custom mapping is the
     * user's deliberate choice, and a typing key (e.g. QWERTY's modifier keys) must stay as it is
     * while a field is focused.
     *
     * A default that rewrites a typing key (the mini QWERTY's T / D / B / J cross) also stands down
     * while the screen has a type-to-search field ([registerFallback]): there, pressing any letter
     * starts the search, and losing four letters to navigation would break searches that start with
     * them. The cross navigates on screens with nothing to type into.
     */
    fun translateForUi(raw: KeyEvent): KeyEvent? {
        var event = mapper.translate(raw) ?: return null
        // The touch keyboard is the input while it is up: a key is a character, not a navigation
        // default, whichever module sent it (the mini QWERTY's T / D / B / J cross above all).
        if (mapper.customModule == null && (!textFocused || typingStripFocused) && !onScreenKeyboard) {
            NavControls.applyDefault(detected, event.keyCode)
                ?.takeUnless { fallbacks.isNotEmpty() && isTypingKey(event.keyCode) }
                ?.let { event = event.withCode(it) }
        }
        return event
    }

    /**
     * Activity-level hook (`dispatchKeyEvent`). Detects the T9 module and, when no field is focused,
     * sends typing keys to the screen's main field so typing starts without touching the screen.
     *
     * While the on-screen keyboard is up it is the input instead: every key is left to the platform,
     * which hands it to the focused field as the character printed on it. T9 must not translate it
     * (`1` is `1`, not `.`), and a press must not focus the field behind the keyboard's bar.
     *
     * The same goes while focus is in the action bar: the typing strip's buttons are the field's own
     * controls, so OK presses the focused button and the arrows move between buttons instead of
     * typing.
     */
    fun dispatch(event: KeyEvent): Boolean {
        observe(event)
        if (!typing || onScreenKeyboard || typingStripFocused) return false
        session?.let { return it.onKeyEvent(event) }
        val target = fallbacks.lastOrNull()
        if (target != null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && isTypingKey(event.keyCode)) {
            target.activate()
            target.focus.requestFocus()
            return session?.onKeyEvent(event) ?: false
        }
        return false
    }

    /** Infers the attached module from a hardware key event. */
    fun observe(event: KeyEvent) {
        // Virtual keyboards that send key events mark them; everything else is physical. The
        // source isn't checked: remapping tools (e.g. Key Mapper) and injected events can arrive
        // with source 0, while the keypad itself reports keyboard|gamepad.
        if (event.flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0) return
        if (event.action != KeyEvent.ACTION_DOWN) return
        // A custom mapping was chosen on purpose: no key may switch it away.
        if (mapper.customModule != null) return
        val detected = KeypadDetector.moduleFor(event) ?: return
        val sameHardware = detected == lastDetected
        lastDetected = detected
        // A module the user chose in a UI stands while the same hardware keeps reporting itself:
        // the keys it overruled - the D-pad above all - must not undo the choice on the next press.
        // A different module means a different keypad, which has the last word.
        if (chosen != null) {
            if (sameHardware) return
            chosen = null
        }
        useModule(detected)
    }

    /**
     * Applies the module the input devices name, for a launch where no key has been pressed yet.
     * Returns the module found, or null when the attached keypad can only be told from its keys.
     */
    fun observeAttached(): KeypadModule? {
        if (mapper.customModule != null) return null
        val attached = KeypadDetector.attachedModule() ?: return null
        chosen = null
        lastDetected = attached
        useModule(attached)
        return attached
    }

    /**
     * Applies a module the user chose in a UI (a settings row, the welcome page's cycle) rather
     * than from a key. [observe] keeps detecting, but leaves this alone while it names the same
     * module; different hardware replaces it. [useModule] stays the plain entry point for a module
     * read from the keys or restored at launch.
     */
    fun chooseModule(next: KeypadModule) {
        chosen = next
        useModule(next)
    }

    /** Starts loading the dictionary early (a field gained focus) so the first key is predicted. */
    internal fun prepare() {
        if (typing) loadResources()
    }

    /** Settles any word being typed (before the Options bar takes over, for example). */
    fun finishTyping() {
        session?.finish()
    }

    /**
     * The chrome action a held key performs, or null when the key keeps its tap.
     *
     * Holds are defaults, like [translateForUi]: a custom mapping replaces them, a text field that
     * owns the keypad keeps OK/Enter for typing, and a press from another input device (a Bluetooth
     * keyboard or a headset) is not the keypad.
     */
    fun holdAction(code: Int, source: KeyEvent): Int? {
        if (mapper.customModule != null || textFocused || onScreenKeyboard) return null
        if (!KeypadDetector.isKeypadEvent(source.device?.name, source.deviceId)) return null
        return NavControls.holdFor[module]?.get(code)
    }

    internal fun registerFallback(focus: FocusRequester, activate: () -> Unit = {}) {
        fallbacks.add(TypingTarget(focus, activate))
    }
    internal fun unregisterFallback(focus: FocusRequester) {
        fallbacks.removeAll { it.focus === focus }
    }

    private fun loadResources() {
        if (wordsJob != null || loadWords == null) return
        wordsJob = scope.launch {
            val loaded = withContext(Dispatchers.Default) {
                runCatching { loadWords.invoke() }.getOrDefault(T9Words.Empty)
            }
            words = loaded
            // Keys typed while the dictionary was loading get real suggestions now.
            session?.let { engine.refresh(it.buffer) }
            val learned = withContext(Dispatchers.IO) { readUserWords() }
            learned.forEach { (word, count) -> repeat(count.coerceAtMost(50)) { userWords.learn(word) } }
        }
    }

    private fun scheduleSave() {
        val file = userWordsFile ?: return
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DELAY_MS)
            val snapshot = userWords.snapshot()
            withContext(Dispatchers.IO) {
                try {
                    val tmp = File(file.parentFile, file.name + ".tmp")
                    tmp.writeText(snapshot.entries.joinToString("\n") { "${it.key}\t${it.value}" })
                    tmp.renameTo(file)
                } catch (_: IOException) {
                    // Learning is best-effort.
                }
            }
        }
    }

    private fun readUserWords(): Map<String, Int> {
        val file = userWordsFile ?: return emptyMap()
        return try {
            file.readLines().mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) null else line.substring(0, tab) to (line.substring(tab + 1).toIntOrNull() ?: 1)
            }.toMap()
        } catch (_: IOException) {
            emptyMap()
        }
    }

    companion object {
        private const val SAVE_DELAY_MS = 2_000L

        fun isTypingKey(code: Int) = code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ||
            code == KeyEvent.KEYCODE_STAR || code == KeyEvent.KEYCODE_POUND || code == KeyEvent.KEYCODE_DEL ||
            code in QwertyLayout.letters || code == KeyEvent.KEYCODE_SPACE

        /**
         * The keypad for an app. [preferences] supplies the module choice and custom profiles;
         * the dictionary loads off the main thread the first time T9 is used.
         */
        fun create(context: Context, scope: CoroutineScope, preferences: KeypadPreferences): Keypad {
            val app = context.applicationContext
            return Keypad(
                preferences = preferences,
                userWordsFile = File(app.filesDir, "t9_user_words.txt"),
                scope = scope,
                loadWords = { app.assets.open("t9/en_words.txt").bufferedReader().use { T9Words.parse(it.readText()) } },
                initialModule = preferences.module()
                    // Before modules were told apart, T9 was the only one that typed.
                    ?: if (preferences.legacyT9()) KeypadModule.T9 else KeypadModule.Sundial,
                longPressMs = KeypadTiming.LONG_PRESS_MS,
                mapper = KeyMapper.create(preferences)
            )
        }

        /** A keypad for previews and tests, with an in-memory dictionary. */
        fun forTesting(
            scope: CoroutineScope,
            words: T9Words,
            module: KeypadModule = KeypadModule.T9,
            mapper: KeyMapper = KeyMapper.forTesting(),
            longPressMs: Long = KeypadTiming.LONG_PRESS_MS
        ) = Keypad(null, null, scope, null, module, mapper = mapper, longPressMs = longPressMs).also { it.words = words }
    }
}

internal fun KeyEvent.withCode(code: Int) = KeyEvent(downTime, eventTime, action, code, repeatCount, metaState, deviceId, scanCode, flags, source)

val LocalKeypad = staticCompositionLocalOf<Keypad?> { null }
