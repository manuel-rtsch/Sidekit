package hrln.interactive.sidekit.design.components

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.speech.SpeechRecognizer
import android.view.autofill.AutofillManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.autofill.contentType
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import hrln.interactive.sidekit.design.R
import hrln.interactive.sidekit.design.action.ActionMotion
import hrln.interactive.sidekit.design.action.ActionTone
import hrln.interactive.sidekit.design.action.LocalChrome
import hrln.interactive.sidekit.design.action.PublishActionOverride
import hrln.interactive.sidekit.design.action.SideAction
import hrln.interactive.sidekit.design.icons.SidekitIcon
import hrln.interactive.sidekit.design.input.Dictation
import hrln.interactive.sidekit.design.input.KeypadModule
import hrln.interactive.sidekit.design.input.LocalKeypad
import hrln.interactive.sidekit.design.input.QwertyLayout
import hrln.interactive.sidekit.design.input.SymbolSet
import hrln.interactive.sidekit.design.input.T9Engine
import hrln.interactive.sidekit.design.input.T9Mode
import hrln.interactive.sidekit.design.input.T9Session
import hrln.interactive.sidekit.design.input.TextFieldT9Buffer
import hrln.interactive.sidekit.design.input.insertDictated
import hrln.interactive.sidekit.design.input.rememberDictation
import hrln.interactive.sidekit.design.theme.SidekitTheme
import kotlinx.coroutines.delay

/**
 * The SideKit text field. With the Sundial or game controller attached it behaves like any text
 * field, using the virtual keyboard. With a keypad that has letters (T9, mini QWERTY) the virtual
 * keyboard never opens: keys are typed by multi-tap (the letter still cycling is highlighted
 * inline) and the action bar turns into word completions for the letters so far (tap one, or
 * D-pad left / right and OK, to finish the word).
 *
 * When no word is being typed the bar shows the input mode (tap to switch letters / numbers),
 * dictation (speak a phrase; it goes in at the cursor) and Done, which ends typing and gives the
 * screen its own actions back. With the virtual keyboard, dictation is the keyboard's own mic.
 *
 * A single-line field hands D-pad Up / Down to focus navigation instead of the caret: there is no
 * second line to move within, and on a keypad that types the field is the only focused thing on
 * screen, so Up / Down are how the rest of the screen is reached again. The typing strip is on that
 * way: D-pad Down from the field lands on its mode button (then the mic and Done), and Up from the
 * strip gives the field back. Multi-line fields keep the caret. On the mini QWERTY, whose direction cross types letters while a field owns the keypad,
 * tapping the suggestion rocker with nothing to complete also leaves the field, and holding it
 * leaves while finishing the word.
 *
 * @param label a short name for the field, shown above the text while the on-screen keyboard's
 *   focus bar replaces the screen. Null keeps the bar to its placeholder and text.
 * @param keyboardFocusBar replace the screen with this field's bar while the on-screen keyboard
 *   is up. Off for a screen that already yields its own way to the keyboard (a search screen that
 *   keeps its category row), so the two layouts never fight.
 * @param focusOnKeypad make this the screen's main field: typing on the keypad while nothing is
 *   focused starts typing here.
 * @param dictation offer the typing bar's mic. Off for fields that take numbers or a fixed format,
 *   for private text that shouldn't go to a speech service, and for screens with their own mic.
 *   A masked field (see [masked]) never offers it.
 * @param keyboardType the keyboard the virtual IME opens: text, URI, password and so on.
 * @param autoCorrectEnabled ask the keyboard for autocorrect; null leaves it to the IME.
 * @param masked renders the text as dots, e.g. a password. A masked field hides T9 suggestions and
 *   the composing highlight, because a suggested word would be a guess about a secret that the
 *   field is supposed to conceal, and it is always single-line. Pair it with
 *   `KeyboardType.Password` for the password keyboard.
 * @param autoFocus focus the field as the screen opens, without the user reaching it first.
 * @param startTypingOnFocus let that focus also start typing: the keypad session and its strip are
 *   published with it. Off leaves the field focused but quiet, so a screen can put the cursor on an
 *   editable title while the keypad still walks the rows; a typed key or a tap then starts the strip.
 * @param imeAction the keyboard's action key. Null keeps the historical derivation: `Done` when
 *   [onDone] is set, `Default` otherwise.
 * @param onNext runs when the action key is `Next`; the caller moves the focus and the keyboard
 *   stays up, so a form is filled without returning the screen's actions.
 * @param contentType the autofill hint for this field, so a password manager can fill it. A field
 *   focused by a keypad that types dismisses the platform's autofill picker instead, and does not
 *   publish the hint: the picker is a window of its own that takes the cursor and every key, and
 *   with no on-screen keyboard up there is nothing to hand them back to.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun SidekitTextField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = SidekitTheme.typography.body,
    placeholder: String? = null,
    label: String? = null,
    keyboardFocusBar: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    focusOnKeypad: Boolean = false,
    singleLine: Boolean = false,
    onDone: (() -> Unit)? = null,
    autoFocus: Boolean = false,
    startTypingOnFocus: Boolean = true,
    trailingTypingAction: SideAction? = null,
    onKeypadFocus: (() -> Unit)? = null,
    dictation: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    autoCorrectEnabled: Boolean? = null,
    masked: Boolean = false,
    imeAction: ImeAction? = null,
    onNext: (() -> Unit)? = null,
    contentType: ContentType? = null
) {
    val keypad = LocalKeypad.current
    val chrome = LocalChrome.current
    // Focus can sit in the action bar below the screen. When that bar is a field's typing strip,
    // the cursor is on the strip's own mode / dictation / Done buttons, not off the field.
    val barFocused = chrome?.barFocused == true && chrome.barIsOverride
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // An auto-focused field counts as focused from its first frame, so the T9 bar is published in
    // the same frame as the screen and the action bar morphs once, not twice.
    var focused by remember { mutableStateOf(autoFocus) }
    var awaitingFocus by remember { mutableStateOf(autoFocus) }
    // Done in the typing strip closes it. Clearing focus can hand it straight back to the field
    // (Android focuses the first focusable when the owner loses focus), so remember the intent:
    // the next keypad key or a tap in the field opens the strip again.
    var typingDismissed by remember { mutableStateOf(false) }
    // A field can own the focus without owning the keypad yet: the cursor is on it, the screen's
    // own actions stay in the bar, and the first typed key or a tap starts the strip. A field that
    // starts typing on focus is already there.
    var typingStarted by remember(startTypingOnFocus) { mutableStateOf(startTypingOnFocus) }
    if (autoFocus) LaunchedEffect(Unit) { focusRequester.requestFocus() }
    // Where the field goes when the keypad asks to get out of it: the nearest control that way, or
    // nowhere when the screen has none, which is still better than staying in the field.
    val leaveField: (FocusDirection) -> Unit = { direction ->
        if (!focusManager.moveFocus(direction)) focusManager.clearFocus()
    }
    val leaveFromKeypad by rememberUpdatedState { leaveField(FocusDirection.Down) }
    val session = remember(keypad, state) {
        keypad?.let {
            T9Session(
                it,
                TextFieldT9Buffer(state),
                scope,
                onEscape = { leaveFromKeypad() },
                onTyping = {
                    typingDismissed = false
                    typingStarted = true
                }
            )
        }
    }
    // What `*` and the mini QWERTY's SYM cycle: an address leads with `:` and `/`, a search box
    // does not. Read by the session, so the ring is the field's and never another field's.
    val qwerty = keypad?.module == KeypadModule.Qwerty
    val symbols = remember(keyboardType, qwerty) { SymbolSet.of(keyboardType).ring(qwerty) }
    SideEffect { session?.symbols = symbols }
    val t9 = keypad?.typing == true
    // Next means "hand the typing on", Done means "I am finished with this field". Asking for Next
    // without a target leaves the ordinary action in place rather than a key that does nothing.
    val resolvedImeAction = when (imeAction) {
        ImeAction.Next -> when {
            onNext != null -> ImeAction.Next
            onDone != null -> ImeAction.Done
            else -> ImeAction.Default
        }

        null -> if (onDone != null) ImeAction.Done else ImeAction.Default

        else -> imeAction
    }
    // The field as the keyboard's focus bar sees it. The bar is drawn by the canvas, above the
    // screen, while the on-screen keyboard is up; this descriptor is what it inherits.
    val entryHost = LocalTextEntryHost.current?.takeIf { keyboardFocusBar }
    val entry = remember(state, focusRequester) { TextEntry(state) { focusRequester.requestFocus() } }
    SideEffect {
        entry.label = label
        entry.placeholder = placeholder
        entry.textStyle = textStyle
        entry.masked = masked
        entry.singleLine = singleLine
        entry.keyboardType = keyboardType
        entry.autoCorrectEnabled = autoCorrectEnabled
        entry.imeAction = resolvedImeAction
        entry.onDone = onDone
        entry.onNext = onNext
    }
    DisposableEffect(entry, entryHost) {
        entryHost?.register(entry)
        onDispose {
            entryHost?.deactivate(entry)
            entryHost?.unregister(entry)
        }
    }
    // What the action key does: Next hands typing on (the caller moves the caret, the keyboard stays
    // up), everything else wraps the field up.
    val performAction: () -> Unit = {
        if (resolvedImeAction == ImeAction.Next) onNext?.invoke() else onDone?.invoke()
    }
    // The bar's Done also leaves the field. Enter does not: a keypad keeps its mode and the screen
    // keeps the field, which is how the search bar stays open after a submit.
    val finishAndLeave: () -> Unit = {
        session?.finish()
        typingDismissed = true
        if (resolvedImeAction != ImeAction.Next) focusManager.clearFocus()
        performAction()
    }

    val activateOnKeypad by rememberUpdatedState(onKeypadFocus)
    if (focusOnKeypad && keypad != null) {
        DisposableEffect(keypad, focusRequester) {
            keypad.registerFallback(focusRequester) { activateOnKeypad?.invoke() }
            onDispose { keypad.unregisterFallback(focusRequester) }
        }
    }
    DisposableEffect(keypad, session) {
        onDispose { if (keypad?.session === session) keypad?.session = null }
    }
    // The typing strip stays while the cursor is in it: Down from the field lands on the mode
    // button instead of the screen's own action bar, and the field gets the keypad back on the
    // way up. The session identity keeps a move to another field from clearing that field's own.
    LaunchedEffect(focused, barFocused) {
        if (!focused && !barFocused && keypad?.session === session) {
            session?.finish()
            keypad?.session = null
            // The next visit starts as this one did: a quiet field stays quiet until typed in.
            typingStarted = startTypingOnFocus
        }
    }
    // The module was swapped mid-edit: put the virtual keyboard away for a keypad with letters,
    // bring it up for one without (Sundial, game controller).
    var lastT9 by remember { mutableStateOf(t9) }
    LaunchedEffect(t9, focused) {
        if (focused && t9) {
            keyboard?.hide()
        } else if (focused && lastT9) {
            keyboard?.show()
        }
        lastT9 = t9
    }

    val context = LocalContext.current
    val resources = LocalResources.current
    val speech = rememberDictation()
    // Checked up front so phones without a recogniser never show a mic that can only fail.
    val canDictate = !masked && dictation && remember(context) { SpeechRecognizer.isRecognitionAvailable(context) }
    // A word started on the keypad while listening is finished before the phrase goes in, so the
    // phrase never lands inside it.
    val dictate = {
        session?.finish()
        speech.start {
            session?.finish()
            state.insertDictated(it)
        }
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Focus can move while the permission dialog is up; then the phrase has nowhere to go.
        // A cursor in the typing bar is still this field's, so a phrase from its mic lands here.
        if (granted) {
            if (focused || barFocused) dictate()
        } else {
            Toast.makeText(context, R.string.sk_sidekit_dictation_microphone, Toast.LENGTH_SHORT).show()
        }
    }
    // Leaving the field ends dictation; a phrase still in flight would land in the wrong place.
    LaunchedEffect(focused) { if (!focused) speech.release() }

    // The platform autofill picker is a window of its own: it takes the window focus, and with it
    // every key. On a keypad that types there is no on-screen keyboard to hand the keys back, so
    // the picker would leave the field unfillable. End the session once the picker has had time
    // to appear; the service can only start one per focus, so one dismissal is enough. The
    // on-screen keyboard path keeps autofill untouched.
    val autofill = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.getSystemService(AutofillManager::class.java) else null
    }
    LaunchedEffect(focused, t9, autofill) {
        if (!focused || !t9 || autofill == null) return@LaunchedEffect
        delay(AUTOFILL_PICKER_GRACE_MS)
        runCatching { autofill.cancel() }
    }

    // The typing bar belongs to the keypad. A visible on-screen keyboard is the input instead, and
    // the screen behind it has already given up its own bar to it.
    val imeVisible = LocalImeVisible.current ?: WindowInsets.isImeVisible
    // The strip exists only where the keypad types and the platform keyboard is not the input.
    val stripShown = !typingDismissed && typingStarted && t9 && keypad != null && session != null && !imeVisible
    val typingOwner = focused || (barFocused && keypad?.session === session)
    if (stripShown && typingOwner) {
        PublishActionOverride(
            t9Actions(
                context = context,
                maxSuggestions = if (trailingTypingAction == null) MAX_SHOWN else MAX_SHOWN - 1,
                engine = keypad.engine,
                session = session,
                suggestions = !masked,
                dictation = speech.takeIf { canDictate },
                // With a screen's own (square) trailing button there's no room for Done's label:
                // the other three share the rest of the bar equally, like the home dock.
                compact = trailingTypingAction != null,
                onDictate = {
                    when {
                        speech.listening -> speech.stop()
                        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> dictate()
                        else -> microphone.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onDone = finishAndLeave
            ),
            // The Options key while typing picks the input mode directly.
            options = T9Mode.entries.map { mode ->
                val label = when (mode) {
                    T9Mode.MultiTap -> "abc"
                    T9Mode.Numeric -> "123"
                }
                SideAction(
                    "mode.${mode.name}",
                    label,
                    tone = if (keypad.engine.mode == mode) ActionTone.Primary else ActionTone.Muted,
                    contentDescription = resources.getString(R.string.sk_sidekit_input_mode, label)
                ) { session.setMode(mode) }
            },
            trailingActions = listOfNotNull(trailingTypingAction)
        )
    }

    val colors = SidekitTheme.colors
    val style = remember(textStyle, colors.light) { textStyle.copy(color = colors.light) }
    val scroll = rememberScrollState()
    val layout = remember { mutableStateOf<(() -> TextLayoutResult?)?>(null) }
    val highlightColor = colors.emphasisA1.copy(alpha = 0.55f)
    // Read in the draw phase only: composing a word redraws the field, it doesn't recompose it.
    val highlight: () -> TextRange? = { if (!masked && focused && keypad?.session === session) keypad?.engine?.highlight else null }
    val fieldModifier = modifier
        .focusRequester(focusRequester)
        // A tap in the field reopens the typing strip after Done closed it. Observe the press
        // without consuming it, so the text field keeps its own tap and caret handling.
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                typingDismissed = false
                // A tap is an explicit visit to the field: open its strip even when focus alone
                // was asked to stay quiet.
                typingStarted = true
            }
        }
        .onFocusChanged { f ->
            if (awaitingFocus && !f.isFocused) return@onFocusChanged
            awaitingFocus = false
            focused = f.isFocused
            if (f.isFocused) {
                entryHost?.activate(entry)
            } else {
                // The keyboard's focus bar takes focus from the field while it is up; that is the
                // bar editing the same state, not the user leaving it.
                entryHost?.deactivate(entry)
            }
            if (keypad == null || session == null) return@onFocusChanged
            if (f.isFocused) {
                // Coming back from another field reopens a strip that Done closed; the focus the
                // owner restores to this same field does not.
                if (keypad.session !== session) typingDismissed = false
                keypad.session = session
                keypad.prepare()
            } else if (keypad.session === session) {
                // Settle the word but keep the session: focus may have moved into the typing bar,
                // whose buttons are this field's own. The effect below gives it up when the
                // cursor lands anywhere else.
                session.finish()
            }
        }
        // A one-line field has no vertical caret targets, so Up / Down mean "leave the field"
        // there. Down goes to the field's own typing strip first: the strip is the field's
        // toolbar, and Enter is already the way on to the next field. Up is the way back to the
        // content (the bar hands it back to the field it belongs to), and without a strip both
        // keep the plain spatial move. Intercept before the text field: otherwise it eats Up to
        // move the caret to the line start, and the screen never sees the navigation. Modified
        // arrows stay the text field's (Shift+Up selects, Ctrl+arrows move by words).
        .onPreviewKeyEvent { event ->
            if (!singleLine) return@onPreviewKeyEvent false
            val rocker = keypad?.module == KeypadModule.Qwerty && event.nativeKeyEvent.keyCode == QwertyLayout.SUGGEST
            if (rocker) {
                // The suggestion rocker's tap is left alone while a word is composing (the session
                // cycles completions and a hold leaves). With nothing to complete, a tap leaves.
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0 &&
                    keypad?.engine?.composing != true
                ) {
                    session?.finish()
                    leaveField(FocusDirection.Down)
                    return@onPreviewKeyEvent true
                }
                return@onPreviewKeyEvent false
            }
            if (event.isShiftPressed || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
                return@onPreviewKeyEvent false
            }
            when (event.key) {
                Key.DirectionUp, Key.DirectionDown -> {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                        session?.finish()
                        // Settling the word morphs suggestions back into the mode / mic / Done
                        // buttons, so the key survives the swap even when it just showed words.
                        val toStrip = event.key == Key.DirectionDown &&
                            stripShown && chrome?.focusActionBar(TYPING_MODE_KEY) == true
                        if (!toStrip) {
                            leaveField(
                                if (event.key == Key.DirectionUp) FocusDirection.Up else FocusDirection.Down
                            )
                        }
                    }
                    true
                }

                else -> false
            }
        }
        // Before the IME: on the Sidephone the virtual keyboard stays connected even when hidden,
        // and must not see keypad presses while T9 is typing. While the on-screen keyboard is up it
        // is the input and every key is the field's own character, so T9 stays out of the way.
        .onInterceptKeyBeforeSoftKeyboard { event ->
            if (keypad == null || session == null || imeVisible) return@onInterceptKeyBeforeSoftKeyboard false
            val native = keypad.translate(event.nativeKeyEvent) ?: return@onInterceptKeyBeforeSoftKeyboard true
            keypad.observe(native)
            if (!keypad.typing) return@onInterceptKeyBeforeSoftKeyboard false
            val enter = native.keyCode == android.view.KeyEvent.KEYCODE_ENTER || native.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER
            if (enter && singleLine) {
                // OK takes a highlighted completion first; otherwise it submits.
                if (session.handleOk(native)) return@onInterceptKeyBeforeSoftKeyboard true
                // A one-line field has no newline: Enter / OK is the field's action.
                if (native.action == android.view.KeyEvent.ACTION_DOWN && native.repeatCount == 0) {
                    session.finish()
                    performAction()
                }
                true
            } else {
                session.onKeyEvent(native)
            }
        }
        // Autofill keeps the hint on the field itself, not on the card around it. A keypad that
        // types does not publish it: the platform's picker window would take the cursor and the
        // keys that are the whole input, and there is no on-screen keyboard to hand them to.
        .then(if (contentType != null && keypad?.typing != true) Modifier.contentType(contentType) else Modifier)
    val fieldKeyboardOptions = KeyboardOptions(
        autoCorrectEnabled = autoCorrectEnabled,
        keyboardType = keyboardType,
        showKeyboardOnFocus = !t9,
        imeAction = resolvedImeAction
    )
    val fieldKeyboardAction = when {
        resolvedImeAction == ImeAction.Next -> onNext?.let { next -> KeyboardActionHandler { next() } }
        onDone != null -> KeyboardActionHandler { onDone() }
        else -> null
    }
    val fieldDecoration: TextFieldDecorator = { field ->
        Box(
            Modifier.drawBehind {
                // The T9 word being formed: a soft highlight behind the text, drawn from the text
                // layout, so the cursor stays a plain caret (no selection handles).
                val range = highlight() ?: return@drawBehind
                val result = layout.value?.invoke() ?: return@drawBehind
                val len = result.layoutInput.text.length
                if (range.collapsed || range.max > len) return@drawBehind
                val path = result.getPathForRange(range.min, range.max)
                val dx = if (singleLine) -scroll.value.toFloat() else 0f
                val dy = if (singleLine) 0f else -scroll.value.toFloat()
                translate(dx, dy) { drawPath(path, highlightColor) }
            }
        ) {
            if (placeholder != null && state.text.isEmpty()) SidekitText(placeholder, style = textStyle, color = colors.surfaceA6)
            field()
        }
    }
    if (masked) {
        // A secure field obfuscates the text and keeps it off the semantics tree, so an
        // accessibility service cannot read the secret out of it. It is single-line by design:
        // a password is never a paragraph.
        BasicSecureTextField(
            state = state,
            modifier = fieldModifier,
            textStyle = style,
            cursorBrush = SolidColor(colors.light),
            keyboardOptions = fieldKeyboardOptions,
            onKeyboardAction = fieldKeyboardAction,
            onTextLayout = { getResult -> layout.value = getResult },
            decorator = fieldDecoration,
            textObfuscationMode = TextObfuscationMode.RevealLastTyped,
            scrollState = scroll
        )
    } else {
        BasicTextField(
            state = state,
            modifier = fieldModifier,
            textStyle = style,
            cursorBrush = SolidColor(colors.light),
            keyboardOptions = fieldKeyboardOptions,
            onKeyboardAction = fieldKeyboardAction,
            lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(),
            scrollState = scroll,
            onTextLayout = { getResult -> layout.value = getResult },
            decorator = fieldDecoration
        )
    }
}

/**
 * [SidekitTextField] for a plain `String` value. The field keeps its own [TextFieldState] (T9
 * composes inside it) and reports text changes through [onValueChange].
 */
@Composable
fun SidekitTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = SidekitTheme.typography.body,
    placeholder: String? = null,
    label: String? = null,
    keyboardFocusBar: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    focusOnKeypad: Boolean = false,
    singleLine: Boolean = false,
    onDone: (() -> Unit)? = null,
    autoFocus: Boolean = false,
    startTypingOnFocus: Boolean = true,
    dictation: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    autoCorrectEnabled: Boolean? = null,
    masked: Boolean = false,
    imeAction: ImeAction? = null,
    onNext: (() -> Unit)? = null,
    contentType: ContentType? = null
) {
    val state = rememberTextFieldState(value)
    val latest by rememberUpdatedState(onValueChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { latest(it) }
    }
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    SidekitTextField(
        state = state,
        modifier = modifier,
        textStyle = textStyle,
        placeholder = placeholder,
        label = label,
        keyboardFocusBar = keyboardFocusBar,
        focusRequester = focusRequester,
        focusOnKeypad = focusOnKeypad,
        singleLine = singleLine,
        onDone = onDone,
        autoFocus = autoFocus,
        startTypingOnFocus = startTypingOnFocus,
        dictation = dictation,
        keyboardType = keyboardType,
        autoCorrectEnabled = autoCorrectEnabled,
        masked = masked,
        imeAction = imeAction,
        onNext = onNext,
        contentType = contentType
    )
}

/**
 * How long after a typing field takes focus the platform autofill picker is asked to close. The
 * service answers asynchronously, so cancelling on the focus event itself would arrive before the
 * picker exists.
 */
private const val AUTOFILL_PICKER_GRACE_MS = 400L

/** The typing strip's mode button; Down from the field asks for it by name. */
internal const val TYPING_MODE_KEY = "t9.0"

/**
 * The keypad typing action bar. Keys are positional (`t9.0`, `t9.1`, `t9.2`) so the bar's buttons
 * are reused as the completions change: each key press swaps labels in place and the strip grows
 * or shrinks between one and three buttons, instead of rebuilding.
 */
private fun t9Actions(context: Context, engine: T9Engine, session: T9Session, suggestions: Boolean, dictation: Dictation?, compact: Boolean, maxSuggestions: Int, onDictate: () -> Unit, onDone: () -> Unit): List<SideAction> {
    // The mode button is the strip's first slot and stays there. It is the only way from the strip
    // to 123 without the keypad, Down from the field asks for it by name, and a slot that switches
    // between "Abc" and "type this symbol" is a slot that types a colon when the user wanted
    // digits. So the ring sits beside it, never on top of it.
    val mode = SideAction(
        TYPING_MODE_KEY,
        engine.modeLabel,
        tone = ActionTone.Muted,
        weight = if (compact) 1f else 0.8f,
        dense = true,
        motion = ActionMotion.Up,
        contentDescription = context.getString(R.string.sk_sidekit_input_mode, engine.modeLabel)
    ) {
        session.setMode(if (engine.mode == T9Mode.MultiTap) T9Mode.Numeric else T9Mode.MultiTap)
    }
    // A symbol still cycling owns what is left of the bar: the field's own ring is the answer to
    // "what does * do here", and it is on screen for as long as the tap is undecided. The window
    // slides with the ring, so a long ring stays readable in the strip's few slots.
    val ring = engine.symbolRing
    if (ring != null) {
        val start = engine.symbolRingIndex.coerceIn(0, ring.lastIndex)
        val shown = minOf((maxSuggestions - 1).coerceAtLeast(1), ring.length)
        return listOf(mode) + (0 until shown).map { offset ->
            val index = (start + offset) % ring.length
            val symbol = ring[index].toString()
            SideAction(
                key = "t9.sym.$offset",
                label = symbol,
                tone = if (offset == 0) ActionTone.Primary else ActionTone.Muted,
                weight = 0.8f,
                dense = true,
                contentDescription = context.getString(R.string.sk_sidekit_symbol, symbol)
            ) { session.pickSymbol(index) }
        }
    }
    if (engine.composing && suggestions) {
        return engine.candidates.take(maxSuggestions).mapIndexed { i, word ->
            val chosen = i == engine.selected
            SideAction(
                key = "t9.$i",
                label = word,
                tone = if (chosen) ActionTone.Primary else ActionTone.Muted,
                // Longer words get more room so suggestions rarely truncate.
                weight = 1f + 0.12f * word.length + if (chosen) 0.4f else 0f,
                dense = true,
                contentDescription = context.getString(R.string.sk_sidekit_suggestion, word)
            ) { session.pick(i) }
        }
    }
    return listOfNotNull(
        mode,
        // No mic for digits: a number is quicker to key than to say.
        if (dictation != null && engine.mode != T9Mode.Numeric) {
            SideAction(
                "t9.1",
                icon = if (dictation.listening) SidekitIcon.MicOff else SidekitIcon.Mic,
                tone = if (dictation.listening) ActionTone.Primary else ActionTone.Muted,
                // Crowded, the bar's buttons take equal shares, like the home dock.
                square = !compact,
                motion = ActionMotion.Up,
                contentDescription = context.getString(if (dictation.listening) R.string.sk_sidekit_dictate_stop else R.string.sk_sidekit_dictate),
                onClick = onDictate
            )
        } else {
            null
        },
        SideAction(
            "t9.2",
            if (compact) null else context.getString(R.string.sk_sidekit_done),
            SidekitIcon.Check,
            iconAtEnd = !compact,
            tone = ActionTone.Secondary,
            motion = ActionMotion.Up,
            contentDescription = context.getString(R.string.sk_sidekit_done_typing),
            onClick = onDone
        )
    )
}

private const val MAX_SHOWN = 3

/** Whether T9 typing is active anywhere (for screens that adapt, e.g. to keep their title visible). */
@Composable
fun rememberT9Active(): Boolean = LocalKeypad.current?.typing == true

/**
 * The on-screen keyboard's visibility as the typing bar sees it. Null reads the window. Internal so
 * tests can pin the state; the bar must not publish itself over a visible IME.
 */
internal val LocalImeVisible = staticCompositionLocalOf<Boolean?> { null }
