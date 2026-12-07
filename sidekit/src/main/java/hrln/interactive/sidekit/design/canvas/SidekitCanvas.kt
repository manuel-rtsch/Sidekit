package hrln.interactive.sidekit.design.canvas

import android.view.ViewTreeObserver
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import hrln.interactive.sidekit.design.action.ActionBarHeightTouch
import hrln.interactive.sidekit.design.action.ActionBarHost
import hrln.interactive.sidekit.design.action.ActionBarRoom
import hrln.interactive.sidekit.design.action.ActionTone
import hrln.interactive.sidekit.design.action.ChromeState
import hrln.interactive.sidekit.design.action.HeaderHost
import hrln.interactive.sidekit.design.action.LocalActionBarHeight
import hrln.interactive.sidekit.design.action.LocalActionBarVisibleHeight
import hrln.interactive.sidekit.design.action.LocalActionBarRoom
import hrln.interactive.sidekit.design.action.LocalTouchMode
import hrln.interactive.sidekit.design.action.actionBarTarget
import hrln.interactive.sidekit.design.action.LocalChrome
import hrln.interactive.sidekit.design.action.LocalHeaderOptionsInset
import hrln.interactive.sidekit.design.action.headerOptionsInset
import hrln.interactive.sidekit.design.components.LocalImeVisible
import hrln.interactive.sidekit.design.components.LocalTextEntryHost
import hrln.interactive.sidekit.design.components.TextEntryHostState
import hrln.interactive.sidekit.design.components.TextEntryOverlay
import hrln.interactive.sidekit.design.input.Keypad
import hrln.interactive.sidekit.design.input.LocalKeypad
import hrln.interactive.sidekit.design.motion.SidekitMotion
import hrln.interactive.sidekit.design.theme.SidekitTheme
import kotlinx.coroutines.delay

/**
 * The shared canvas every Sidekit screen is designed on: 480 wide and at least 640 tall. The width
 * is fixed so rows and the action bar keep their proportions; the height grows on taller keypad
 * phones instead of leaving a letterbox.
 */
object DesignCanvas {
    const val WIDTH = 480
    const val MIN_HEIGHT = 640

    /**
     * Density that fits the 480 x [MIN_HEIGHT] design into [widthPx] x [heightPx], so 1.dp in
     * Sidekit code is exactly 1 Figma px. A portrait panel at least 3:4 tall is width-limited:
     * the canvas fills its width and grows down. A wider panel is height-limited and keeps dark
     * side bars instead of stretching rows sideways.
     */
    fun density(widthPx: Int, heightPx: Int): Float = minOf(widthPx / WIDTH.toFloat(), heightPx / MIN_HEIGHT.toFloat())
}

/** The old Sidephone-only name for [DesignCanvas], kept for published SDK consumers. */
@Deprecated("Use DesignCanvas; the canvas is 480 wide and grows taller on other keypad phones.", ReplaceWith("DesignCanvas"))
object SidephoneCanvas {
    const val WIDTH = DesignCanvas.WIDTH
    const val HEIGHT = DesignCanvas.MIN_HEIGHT

    fun density(widthPx: Int, heightPx: Int): Float = DesignCanvas.density(widthPx, heightPx)
}

/**
 * Lays [content] out on the shared 480-wide design canvas. On the Sidephone this is exactly
 * 480 x 640 and a 1:1 mapping to physical pixels whatever density the system reports. On a taller
 * keypad phone the canvas keeps that width and grows down to fill the display. On a wider screen
 * it stays 640 tall and is centred between dark side bars, since rows and the action bar would only
 * stretch sideways. Font scale is pinned to 1 because sizes follow the design, not the system font
 * setting.
 *
 * The canvas also owns the system chrome every screen shares: the title ([HeaderHost]) and the
 * action bar ([ActionBarHost]), drawn above the screens so they morph between them instead of
 * moving with them. The bar rides on top of the soft keyboard. [keypad] (T9 typing) is provided
 * to text fields here.
 *
 * Overdraw: the activity drops its window background, so the canvas is the only full-screen
 * fill. The dark side bars are only painted when the window is wider than the design.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SidekitCanvas(
    modifier: Modifier = Modifier,
    chrome: ChromeState = remember { ChromeState() },
    keypad: Keypad? = null,
    /** Whether the bar may shrink for the keypad. Apps expose this as a layout setting. */
    adaptiveActionBar: Boolean = true,
    content: @Composable () -> Unit
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val scale = DesignCanvas.density(constraints.maxWidth, constraints.maxHeight)
        val sideBars = constraints.maxWidth - DesignCanvas.WIDTH * scale >= 1f
        if (sideBars) Box(Modifier.fillMaxSize().background(SidekitTheme.colors.dark))
        CompositionLocalProvider(
            LocalDensity provides Density(density = scale, fontScale = 1f),
            LocalChrome provides chrome,
            LocalKeypad provides keypad
        ) {
            val hasFocus = revealFocusOnKeys()
            // The header's Options button is a touch affordance: it follows the window's input
            // mode, so a keypad press hides it again in the same frame it arrives.
            val touchMode = rememberTouchMode()
            // The button's space in the top band, published to the screens: a custom header and a
            // body drawn in that band reserve it so neither runs under the button, and both get the
            // width back as soon as a keypad press takes the button away.
            val optionsInset = headerOptionsInset(touchMode.value, chrome.hasOptions, SidekitTheme.spacing)
            // The bar follows the input that will press it: finger-sized on touch, shorter on a
            // keypad, where the D-pad reaches it without aiming. A bar whose label wraps asks for
            // the taller height for as long as it needs it (see ActionBarRoom), and the change is
            // animated so a mode flip does not make the page jump. The body reserves this plus the
            // bar's gap and bottom padding (see Scaffold).
            val roomRequests = remember { mutableStateMapOf<Any, Boolean>() }
            val needsRoom = roomRequests.isNotEmpty()
            // Tests and previews can pin the mode; the app always follows the window.
            val touch = LocalTouchMode.current ?: touchMode.value
            // The Options bar and a prompt/notice override are lists of labels the user reads, not
            // the screen's own few actions, so they take the roomier height while they are shown
            // even on a keypad. An override also outranks the touch-mode signal: focusing its first
            // button takes the window out of touch mode, and the bar must not shrink under the
            // finger that just opened it. A screen's own bar only grows when a label needs it,
            // through [ActionBarRoom].
            val targetHeight = if (chrome.optionsOpen || chrome.barIsOverride) {
                ActionBarHeightTouch
            } else {
                actionBarTarget(touch, adaptiveActionBar, needsRoom)
            }
            // The bar animates; the page does not. A grow reserves the tall band at once and a
            // shrink keeps the short band's predecessor until the bar has finished, so the body is
            // laid out at most twice per mode flip instead of on every frame of the transition.
            // The frame-by-frame value is published as a State through
            // [LocalActionBarVisibleHeight], so only the bar subscribes to it.
            val visibleHeight = remember { Animatable(targetHeight, Dp.VectorConverter) }
            LaunchedEffect(targetHeight) { visibleHeight.animateTo(targetHeight, SidekitMotion.barHeight) }
            val visible = remember(visibleHeight) { visibleHeight.asState() }
            val animating = visibleHeight.isRunning
            var settled by remember { mutableStateOf(targetHeight) }
            SideEffect { if (!animating) settled = targetHeight }
            val actionBarHeight = maxOf(targetHeight, settled)
            val room = remember(roomRequests) {
                object : ActionBarRoom {
                    override fun request(key: Any, needsRoom: Boolean) {
                        if (needsRoom) roomRequests[key] = true else roomRequests.remove(key)
                    }
                }
            }
            // Screens that publish chrome without a scaffold (camera, video) still need an Up
            // target. The scaffold registers a better one that includes its header.
            val canvasFocus = remember { FocusRequester() }
            DisposableEffect(chrome, canvasFocus) {
                chrome.registerCanvasContentFocus(canvasFocus)
                onDispose { chrome.unregisterCanvasContentFocus(canvasFocus) }
            }
            // The field the on-screen keyboard is typing into. While the IME is up the canvas
            // gives the screen to one bar at the top, so a form is not squeezed into what the
            // keyboard leaves. The screen stays composed underneath (its state must survive) but
            // paints nothing and is invisible to accessibility.
            val textEntry = remember { TextEntryHostState() }
            val imeVisible = LocalImeVisible.current ?: WindowInsets.isImeVisible
            // While the on-screen keyboard is up its keys are the input: the keypad leaves them to
            // the focused field one character at a time instead of typing them through T9.
            SideEffect { keypad?.onScreenKeyboard = imeVisible }
            // Keys pressed while the cursor is in the typing strip belong to its buttons, even
            // though the field's session stays alive behind it. The screen's own action bar keeps
            // the old behaviour: typing still starts in the screen's main field. Read the state in
            // composition so the canvas recomposes (and republishes the flag) when it changes.
            val typingStripFocused = chrome.barFocused && chrome.barIsOverride
            SideEffect { keypad?.typingStripFocused = typingStripFocused }
            LaunchedEffect(textEntry.active, imeVisible) {
                if (textEntry.active != null && imeVisible) {
                    textEntry.expand()
                } else {
                    if (textEntry.expanded) {
                        // The IME can blink while focus moves between two fields; a short grace
                        // keeps the screen from flashing back for that one frame.
                        delay(IME_HIDE_GRACE_MS)
                        textEntry.collapse()
                    }
                    // A finished bar may be put away while the keyboard is still closing; the
                    // next focus is allowed to open it again once the IME is actually down.
                    if (!imeVisible) textEntry.clearDismissed()
                }
            }
            Box(
                modifier = Modifier
                    // Design width, full height: the width is exactly 480 on any panel at least
                    // 3:4 tall, and the height is 640 or more.
                    .width(DesignCanvas.WIDTH.dp)
                    .fillMaxHeight()
                    .onFocusChanged { hasFocus.value = it.hasFocus }
                    // Keep the content's last focused child saved for the action bar's Up key.
                    // The press records where focus is before the move, the release where it
                    // landed; while focus is in the bar saveContentFocus() is a no-op, so the
                    // memory survives.
                    .onPreviewKeyEvent { event ->
                        if (event.key.isNavigationKey) chrome.saveContentFocus()
                        false
                    }
                    // Screens slide during navigation; keep them inside the panel.
                    .clipToBounds()
                    .background(SidekitTheme.colors.surfaceA1)
            ) {
                // The bar height is provided around the chrome hosts too, not just the screens:
                // both the bar that draws it and the body that reserves room for it must see the
                // same value in the same frame.
                CompositionLocalProvider(
                    LocalHeaderOptionsInset provides optionsInset,
                    LocalTextEntryHost provides textEntry,
                    LocalActionBarHeight provides actionBarHeight,
                    LocalActionBarVisibleHeight provides visible,
                    LocalActionBarRoom provides room
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .focusRequester(canvasFocus)
                            .then(
                                if (textEntry.expanded) {
                                    Modifier.alpha(0f).clearAndSetSemantics {}
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        content()
                    }
                    // Back closes the options bar before it goes back a screen.
                    BackHandler(enabled = chrome.optionsOpen) { chrome.closeOptions() }
                    if (!textEntry.expanded) {
                        HeaderHost(
                            state = chrome,
                            touchMode = touchMode.value,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(start = SidekitTheme.spacing.pagePadding, end = SidekitTheme.spacing.pagePadding, top = SidekitTheme.spacing.pagePadding)
                        )
                        ActionBarHost(
                            state = chrome,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .imePadding()
                                .padding(SidekitTheme.spacing.pagePadding)
                        )
                    }
                    // The rail's main button is the screen's own main action: Sign in, Save, Create.
                    // The action bar is hidden with the rest of the screen, so the form still needs
                    // this one deliberate way out. Options (or a notice) temporarily own the bar; fall
                    // back to the field's Done rather than running one of those.
                    val primary = if (chrome.optionsOpen) {
                        null
                    } else {
                        chrome.bar.actions().lastOrNull {
                            it.label != null && (it.tone == ActionTone.Primary || it.tone == ActionTone.Secondary)
                        }
                    }
                    TextEntryOverlay(textEntry, primary, Modifier.align(Alignment.TopStart))
                }
            }
        }
    }
}

private val Key.isNavigationKey: Boolean
    get() = this == Key.DirectionUp || this == Key.DirectionDown ||
        this == Key.DirectionLeft || this == Key.DirectionRight

/**
 * Whether the window is in touch mode. Android flips this on the first keypad press and back on
 * the first touch, before the event is dispatched, so the header's touch-only Options button can
 * hide and show in the same frame as the input that changed the mode.
 */
@Composable
private fun rememberTouchMode(): MutableState<Boolean> {
    val view = LocalView.current
    val touchMode = remember(view) { mutableStateOf(view.isInTouchMode) }
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnTouchModeChangeListener { touchMode.value = it }
        view.viewTreeObserver.addOnTouchModeChangeListener(listener)
        onDispose { view.viewTreeObserver.removeOnTouchModeChangeListener(listener) }
    }
    return touchMode
}

/**
 * Android swallows the first D-pad press after a touch: it only takes the window out of touch
 * mode. With nothing focused that press would show nothing, so when touch mode ends this focuses
 * the top item, and the first press already shows where you are. A bar that a touch opened — a
 * prompt or the Options list — never got the cursor (see ActionBarHost), so a keypad that takes
 * over while one is showing lands in that bar instead of the page behind it. Returns the state the
 * canvas keeps up to date with whether anything inside it is focused.
 */
@Composable
private fun revealFocusOnKeys(): MutableState<Boolean> {
    val hasFocus = remember { mutableStateOf(false) }
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val chrome = LocalChrome.current
    DisposableEffect(view, chrome) {
        val listener = ViewTreeObserver.OnTouchModeChangeListener { inTouchMode ->
            if (!inTouchMode && !hasFocus.value) {
                // Post the move so an Options hold that is already focusing the action bar can
                // land first; if it did, this fallback sees the focus and stays out of the way.
                view.post {
                    if (hasFocus.value) return@post
                    if (chrome != null && (chrome.optionsOpen || chrome.barIsOverride)) {
                        chrome.focusActionBar()
                    } else {
                        focusManager.moveFocus(FocusDirection.Down)
                    }
                }
            }
        }
        view.viewTreeObserver.addOnTouchModeChangeListener(listener)
        onDispose { view.viewTreeObserver.removeOnTouchModeChangeListener(listener) }
    }
    return hasFocus
}

/** How long the keyboard bar waits after the IME hides, so a focus change between fields does not
 *  flash the screen back for one frame. */
private const val IME_HIDE_GRACE_MS = 150L
