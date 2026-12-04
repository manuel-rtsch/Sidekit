package hrln.interactive.sidekit.design.action

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.restoreFocusedChild
import androidx.compose.ui.focus.saveFocusedChild
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.text.style.TextAlign
import hrln.interactive.sidekit.design.R
import hrln.interactive.sidekit.design.SidekitStrings
import hrln.interactive.sidekit.design.icons.SidekitIcon
import hrln.interactive.sidekit.design.theme.SidekitColors

/** Colour role of an action. */
enum class ActionTone {
    /** The theme colour (the user's chosen case colour): the screen's main way forward. */
    Primary,

    /** Green: commit (save, send, done). */
    Secondary,

    /** Red: destroy. */
    Destructive,

    /** Grey: cancel, undo, back-out, alternatives. */
    Muted;

    fun color(colors: SidekitColors): Color = when (this) {
        Primary -> colors.primaryA1
        Secondary -> colors.successA1
        Destructive -> colors.dangerA1
        Muted -> colors.surfaceA3
    }
}

/**
 * Which way an action's label travels when it appears. Matches the change the action causes,
 * so the button "points" before the user presses it.
 */
enum class ActionMotion {
    /** Enters from the right (goes deeper). */
    Forward,

    /** Enters from the left (goes back). */
    Back,

    /** Rises from below (changes state on this screen). */
    Up,

    /** Scales in on the spot. */
    None
}

/**
 * One button in the action bar.
 *
 * When the bar changes (new screen or new state) each new action takes over an existing button
 * rather than replacing it: first the button with the same [key], then the button the user just
 * pressed, then the remaining buttons in order. Only surplus buttons merge away and only missing
 * ones split out. So a full-width button becomes the left half of a dual bar by shrinking, while
 * its label and colour change in place; nothing flies off-screen.
 *
 * @param weight share of the bar's flexible width relative to the other non-square actions.
 * @param square fixed width equal to the bar's height. Square actions are icon-only.
 * @param dense tighter padding and smaller text, for bars of short choices (T9 suggestions).
 * @param art custom content drawn instead of the icon (e.g. album art). [artKey] identifies it,
 *   so the bar knows when the art actually changed.
 */
@Immutable
class SideAction(
    val key: String,
    val label: String? = null,
    val icon: SidekitIcon? = null,
    val iconAtEnd: Boolean = false,
    val tone: ActionTone = ActionTone.Primary,
    val weight: Float = 1f,
    val square: Boolean = false,
    val motion: ActionMotion = ActionMotion.None,
    val contentDescription: String? = null,
    val dense: Boolean = false,
    /** Keep the Options bar open after this option runs. Use for toggles that should stay visible. */
    val keepOptionsOpen: Boolean = false,
    /** When set, the bar calls [onClick] after this many milliseconds. Used by notices. */
    val autoDismissMs: Long? = null,
    val artKey: Any? = null,
    val art: (@Composable () -> Unit)? = null,
    val onClick: () -> Unit
) {
    init {
        require(label != null || icon != null || art != null) { "SideAction '$key' needs a label, icon or art" }
        require(weight > 0f) { "SideAction '$key' weight must be positive" }
    }

    /** What the user can see; a change here plays the content swap. Click handlers are excluded. */
    internal fun sameContent(other: SideAction): Boolean = label == other.label && icon == other.icon && iconAtEnd == other.iconAtEnd &&
        dense == other.dense && (art == null) == (other.art == null) && artKey == other.artKey

    /** Everything the bar draws or animates is the same; only click handlers (and art lambdas for the same [artKey]) may differ. */
    internal fun sameLook(other: SideAction): Boolean = sameContent(other) && tone == other.tone && weight == other.weight && square == other.square &&
        motion == other.motion && contentDescription == other.contentDescription

    internal val description: String? get() = contentDescription ?: label

    companion object {
        /** Wide button that navigates deeper: label then a right arrow. */
        fun forward(key: String, label: String, onClick: () -> Unit, icon: SidekitIcon = SidekitIcon.ArrowRightAlt) = SideAction(key, label, icon, iconAtEnd = true, motion = ActionMotion.Forward, onClick = onClick)

        /** Wide button that returns: left arrow then label. */
        fun back(key: String, label: String, onClick: () -> Unit) = SideAction(key, label, SidekitIcon.ArrowLeftAlt, motion = ActionMotion.Back, onClick = onClick)

        /**
         * Commit: green, check at the end, rises from below. The screen names the act, the role
         * owns the colour — saving looks the same in every sub-app.
         */
        fun save(key: String, label: String = SidekitStrings.get(R.string.sk_sidekit_action_save, "Save"), onClick: () -> Unit) = SideAction(key, label, SidekitIcon.Check, iconAtEnd = true, tone = ActionTone.Secondary, motion = ActionMotion.Up, onClick = onClick)

        /** Commit that leaves the screen: green, arrow at the end, enters from the right. */
        fun send(key: String, label: String = SidekitStrings.get(R.string.sk_sidekit_action_send, "Send"), onClick: () -> Unit) = SideAction(key, label, SidekitIcon.ArrowRightAlt, iconAtEnd = true, tone = ActionTone.Secondary, motion = ActionMotion.Forward, onClick = onClick)

        /**
         * Take it back: grey, no promise to advance. Cancel and Undo wear the same colour because
         * they make the same promise — nothing happened. [icon] and [motion] default to the
         * reversing pair (left arrow, enters from the left); a themed confirm passes
         * `icon = null, motion = ActionMotion.Up` to stay grey while it dismisses in place.
         */
        fun cancel(
            key: String = "back",
            label: String = SidekitStrings.get(R.string.sk_sidekit_action_cancel, "Cancel"),
            icon: SidekitIcon? = SidekitIcon.ArrowLeftAlt,
            motion: ActionMotion = ActionMotion.Back,
            contentDescription: String? = null,
            onClick: () -> Unit
        ) = SideAction(key, label, icon, tone = ActionTone.Muted, motion = motion, contentDescription = contentDescription, onClick = onClick)

        /**
         * Take a delete back: grey, rises in place, and describes what it restores so the button
         * reads as "Undo delete Barclays" rather than a bare "Undo".
         */
        fun undo(
            key: String = "undo",
            label: String = SidekitStrings.get(R.string.sk_sidekit_action_undo, "Undo"),
            contentDescription: String? = null,
            onClick: () -> Unit
        ) = SideAction(key, label, SidekitIcon.Undo, tone = ActionTone.Muted, motion = ActionMotion.Up, contentDescription = contentDescription, onClick = onClick)

        /**
         * Transient message: dense, grey, rises in place, and dismisses on tap. Prefer [withNotice]
         * so the bar replacement stays one decision rather than a hand-built action.
         */
        fun notice(
            key: String = "notice",
            message: String,
            kind: NoticeKind = NoticeKind.Other,
            onClick: () -> Unit
        ) = SideAction(
            key,
            message,
            tone = ActionTone.Muted,
            dense = true,
            motion = ActionMotion.Up,
            autoDismissMs = kind.autoDismissMs,
            onClick = onClick
        )

        /** Destroy: red, wherever it appears (bar, confirm, Options). [icon] stays optional. */
        fun delete(key: String, label: String = SidekitStrings.get(R.string.sk_sidekit_action_delete, "Delete"), icon: SidekitIcon? = null, onClick: () -> Unit) = SideAction(key, label, icon, tone = ActionTone.Destructive, onClick = onClick)

        /** Square icon-only button. */
        fun square(
            key: String,
            icon: SidekitIcon,
            contentDescription: String,
            onClick: () -> Unit,
            tone: ActionTone = ActionTone.Primary,
            motion: ActionMotion = ActionMotion.None,
            keepOptionsOpen: Boolean = false
        ) = SideAction(
            key,
            icon = icon,
            tone = tone,
            square = true,
            motion = motion,
            contentDescription = contentDescription,
            keepOptionsOpen = keepOptionsOpen,
            onClick = onClick
        )
    }
}

/**
 * The shared title of a screen. [modifier] goes on the title area (the launcher uses it for the
 * clock's tap, long-press and pull-down gestures).
 */
@Immutable
class HeaderSpec(
    val title: String,
    val align: TextAlign = TextAlign.Start,
    val modifier: Modifier = Modifier
)

/**
 * The system chrome every screen shares: one title at the top and one action bar at the bottom,
 * owned by [hrln.interactive.sidekit.design.canvas.SidekitCanvas]. Screens never draw either;
 * they publish what they want with [PublishChrome] and the hosts morph from the previous screen's
 * chrome to the new one. Only the body (the scrollable list) belongs to the screen itself, so a
 * navigation is three separate transitions (title, body, bar) instead of one screen sliding.
 */
@Stable
class ChromeState {
    /**
     * True while focus is anywhere in the action bar. The typing strip's mode, dictation and Done
     * buttons are the focused field's own controls, so the strip (and the field's keypad session)
     * stays while one of them has the cursor; keys then belong to the bar, not to typing.
     */
    var barFocused: Boolean by mutableStateOf(false)
        private set

    internal fun setBarFocused(focused: Boolean) {
        if (barFocused != focused) barFocused = focused
    }

    /** True while the bar shows a temporary strip (a field's typing bar) instead of the screen's. */
    internal val barIsOverride: Boolean get() = overrides.isNotEmpty()

    internal val publishers = mutableStateListOf<ChromePublisher>()

    /** Temporary bars that take over from the screen's (T9 suggestions while typing). */
    internal val overrides = mutableStateListOf<ChromePublisher>()

    /** Key handlers screens registered with [KeysFromActionBar]; the newest one is asked first. */
    internal val barKeys = mutableStateListOf<(KeyEvent) -> Boolean>()

    /** Offers a key pressed while focus is in the action bar to the screen that asked for it. */
    internal fun barKey(event: KeyEvent): Boolean = barKeys.lastOrNull()?.invoke(event) ?: false

    /** Keys whose hold belongs to a screen, with one count per owner (more than one can share). */
    private val reservedHolds = mutableMapOf<Int, Int>()

    /**
     * Claims [keyCode]'s hold for the composition that calls this, and returns the release.
     *
     * A screen can give a key its own hold: the library's held Left/Right steps categories, for
     * example. That must win over a module's chrome hold on the same key, which would otherwise
     * open Search after the category step. The input loop asks [isHoldReserved] before it claims a
     * hold, so the screen's gesture is the only one that fires.
     */
    fun reserveHold(keyCode: Int): () -> Unit {
        reservedHolds[keyCode] = (reservedHolds[keyCode] ?: 0) + 1
        var released = false
        return {
            if (!released) {
                released = true
                val remaining = (reservedHolds[keyCode] ?: 1) - 1
                if (remaining <= 0) reservedHolds.remove(keyCode) else reservedHolds[keyCode] = remaining
            }
        }
    }

    /** True while a screen owns [keyCode]'s hold (see [reserveHold]). */
    fun isHoldReserved(keyCode: Int): Boolean = (reservedHolds[keyCode] ?: 0) > 0

    internal val top: ChromePublisher? get() = publishers.lastOrNull()

    /** Whose options are showing in the bar, if any (see [toggleOptions]). */
    private var optionsOwner: ChromePublisher? by mutableStateOf(null)
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val autoClose = Runnable { closeOptions() }

    /** The publisher the Options key talks to: the typing override if it has options, else the screen. */
    private val optionsSource: ChromePublisher?
        get() = overrides.lastOrNull()?.takeIf { it.options.isNotEmpty() } ?: top

    /** True while the bar shows the current screen's options instead of its actions. */
    val optionsOpen: Boolean
        get() = optionsOwner.let { it != null && it === optionsSource }

    /** True when the current screen publishes at least one option for [toggleOptions]. */
    val hasOptions: Boolean
        get() = optionsSource?.options?.isNotEmpty() == true

    /**
     * The Sundial's held Enter: open the options when the screen has any, otherwise move focus to
     * the main action bar. One gesture always lands focus in some bar, so a screen with nothing to
     * offer in its options still answers the hold.
     */
    fun openOptionsOrFocusBar() {
        if (hasOptions) toggleOptions(focusBar = true) else focusActionBar()
    }

    /**
     * A request to move the cursor into the bar once the new buttons are composed, counted so a
     * repeated press still lands. [focusActionBar] at the moment of the toggle can miss when the
     * bar was empty and its buttons do not exist yet; the host consumes this after recomposing.
     */
    private var pendingBarFocus: String? = null
    internal var barFocusRequests by mutableIntStateOf(0)
        private set

    internal fun requestBarFocus(key: String? = null) {
        pendingBarFocus = key
        barFocusRequests++
    }

    internal fun consumeBarFocusRequest(): String? = pendingBarFocus

    /**
     * The Options key (the keypad's top-right key): every screen's universal "more" button. Swaps
     * the action bar to the screen's [ChromePublisher.options] (plus a close button) and back. A
     * screen without options briefly says so instead of doing nothing. [focusBar] puts the cursor
     * on the first option, which is what a keypad press expects; a touch opening leaves it where
     * it was, since no cursor is visible to the finger.
     */
    fun toggleOptions(focusBar: Boolean = false) {
        handler.removeCallbacks(autoClose)
        if (optionsOpen) {
            optionsOwner = null
        } else {
            val source = optionsSource ?: return
            optionsOwner = source
            if (source.options.isEmpty()) {
                handler.postDelayed(autoClose, NO_OPTIONS_MS)
            } else if (focusBar) {
                requestBarFocus()
            }
        }
        onChange?.invoke()
    }

    fun closeOptions() {
        handler.removeCallbacks(autoClose)
        if (optionsOwner == null) return
        optionsOwner = null
        onChange?.invoke()
    }

    internal fun detached(publisher: ChromePublisher) {
        if (optionsOwner === publisher) optionsOwner = null
    }

    /** The bar to show: open options, else the latest override, else the latest screen's. */
    internal val bar: ActionBarSpec
        get() {
            val owner = optionsOwner
            val source = if (owner != null && owner === optionsSource) owner else overrides.lastOrNull() ?: publishers.lastOrNull()
            val base = if (owner != null && source === owner) {
                owner.optionsBar(::closeOptions)
            } else {
                ActionBarSpec(leading = source?.actions.orEmpty())
            }
            val trailing = source?.trailingActions.orEmpty()
            if (trailing.isEmpty()) return base
            return ActionBarSpec(base.leading, base.trailing + trailing)
        }

    /**
     * Set by the action bar host. Publishers call it from their apply-phase effects so the bar
     * reconciles in the same frame a screen changes, instead of on the host's next recomposition.
     */
    internal var onChange: (() -> Unit)? = null

    /** Set by the title host, for the same reason as [onChange]. */
    internal var onHeaderChange: (() -> Unit)? = null

    internal fun changed() {
        onChange?.invoke()
        onHeaderChange?.invoke()
    }

    /**
     * The current screen's root (header and body), registered by [hrln.interactive.sidekit.design.components.SidekitScaffold].
     * Focus search treats the action bar as stacked over the content, so a plain Up from the bar
     * often finds no geometric candidate. The bar asks this requester instead.
     */
    private var contentFocus: FocusRequester? = null

    /** Fallback for screens that draw their own body without a scaffold (camera, video). */
    private var canvasContentFocus: FocusRequester? = null

    internal fun registerContentFocus(requester: FocusRequester) {
        contentFocus = requester
    }

    internal fun unregisterContentFocus(requester: FocusRequester) {
        if (contentFocus === requester) contentFocus = null
    }

    internal fun registerCanvasContentFocus(requester: FocusRequester) {
        canvasContentFocus = requester
    }

    internal fun unregisterCanvasContentFocus(requester: FocusRequester) {
        if (canvasContentFocus === requester) canvasContentFocus = null
    }

    /**
     * Moves focus to an action button: the one with [key] when it is showing, else the first. The
     * host registers the move because it also has to leave touch mode first: a clickable button is
     * only focusable while Compose's input mode is Keyboard. Used by the Options hold so a long
     * list does not have to be walked to reach the actions, and by apps that want the cursor on a
     * particular button — the close square, say — when a bar appears.
     */
    private var actionBarFocus: ((String?) -> Boolean)? = null

    internal fun registerActionBarFocus(focus: (String?) -> Boolean) {
        actionBarFocus = focus
    }

    internal fun unregisterActionBarFocus(focus: (String?) -> Boolean) {
        if (actionBarFocus === focus) actionBarFocus = null
    }

    fun focusActionBar(key: String? = null): Boolean = actionBarFocus?.invoke(key) ?: false

    private val activeContentFocus: FocusRequester?
        get() = contentFocus ?: canvasContentFocus

    /**
     * Remembers the deepest focused child of the current screen's content. Called after every
     * D-pad move: Compose stores it as a saveable hash, not a node, so it can't go stale.
     * Does nothing (and never clobbers the memory) while focus is outside the content.
     *
     * An app calls this itself before it takes focus away from the page — see
     * [restoreContentFocus] — so the element the user was on is the one they come back to.
     */
    fun saveContentFocus() {
        runCatching { activeContentFocus?.saveFocusedChild() }
    }

    /**
     * Returns the Up key on the action bar to the content. Restores the element that last had
     * focus; if that element is gone (the action replaced the screen), enters the current
     * screen's first focusable element. Returns false if there is nothing to focus.
     */
    fun restoreContentFocus(): Boolean {
        val requester = activeContentFocus ?: return false
        return runCatching {
            requester.restoreFocusedChild() ||
                requester.requestFocus(FocusDirection.Enter) ||
                requester.requestFocus(FocusDirection.Down)
        }.getOrDefault(false)
    }

    /**
     * False for the moment between one screen leaving and the next attaching. Hosts hold their
     * state through it rather than animating towards "nothing".
     */
    internal val hasOwner: Boolean get() = publishers.isNotEmpty() || overrides.isNotEmpty()

    private companion object {
        const val NO_OPTIONS_MS = 1_200L
    }
}

internal class ChromePublisher {
    // Referential: a new list from a recomposed screen must reach the host so its click handlers
    // are fresh. The host itself only animates when visible content differs.
    var actions: List<SideAction> by mutableStateOf(emptyList(), referentialEqualityPolicy())
    var trailingActions: List<SideAction> by mutableStateOf(emptyList(), referentialEqualityPolicy())
    var header: HeaderSpec? by mutableStateOf(null, referentialEqualityPolicy())
    var options: List<SideAction> by mutableStateOf(emptyList(), referentialEqualityPolicy())

    private var bar: ActionBarSpec? = null
    private var barFor: List<SideAction>? = null

    /**
     * The options as an action bar: each option closes the bar after running, and a square close
     * button owns the trailing edge. Cached per options list so the bar host sees a stable spec
     * while open.
     */
    fun optionsBar(close: () -> Unit): ActionBarSpec {
        val opts = options
        if (barFor === opts) bar?.let { return it }
        val built = if (opts.isEmpty()) {
            ActionBarSpec(
                leading = listOf(SideAction("options.none", SidekitStrings.get(R.string.sk_sidekit_options_none, "No options here"), tone = ActionTone.Muted, motion = ActionMotion.Up, onClick = close))
            )
        } else {
            ActionBarSpec(
                leading = opts.map { o ->
                    SideAction(
                        "options.${o.key}", o.label, o.icon, o.iconAtEnd, o.tone, o.weight, o.square,
                        ActionMotion.Up, o.contentDescription, dense = o.dense || opts.size > 2, artKey = o.artKey, art = o.art
                    ) {
                        if (!o.keepOptionsOpen) close()
                        o.onClick()
                    }
                },
                trailing = listOf(SideAction.square("options.close", SidekitIcon.Close, SidekitStrings.get(R.string.sk_sidekit_options_close, "Close options"), close, tone = ActionTone.Muted))
            )
        }
        bar = built
        barFor = opts
        return built
    }
}

val LocalChrome = staticCompositionLocalOf<ChromeState?> { null }

/**
 * Lets the current screen see key presses while focus is in the action bar. The bar is drawn by
 * the canvas, outside the screen's body, so a key handler on the body never hears them: a screen
 * that takes keypad digits anywhere (the contacts search) registers them here too.
 */
@Composable
fun KeysFromActionBar(onKey: (KeyEvent) -> Boolean) {
    val chrome = LocalChrome.current ?: return
    val latest by rememberUpdatedState(onKey)
    DisposableEffect(chrome) {
        val handler: (KeyEvent) -> Boolean = { latest(it) }
        chrome.barKeys += handler
        onDispose { chrome.barKeys -= handler }
    }
}

/**
 * Publishes this screen's title and actions while it is composed.
 *
 * Last attached wins, so the screen that most recently appeared owns the chrome. A screen that is
 * still composed while leaving keeps updating its own entry without taking the chrome back.
 */
@Composable
fun PublishChrome(
    header: HeaderSpec?,
    actions: List<SideAction>,
    options: List<SideAction> = emptyList(),
    trailingActions: List<SideAction> = emptyList()
) {
    val chrome = LocalChrome.current ?: return
    Publish(chrome, chrome.publishers) {
        it.header = header
        it.actions = actions
        it.options = options
        it.trailingActions = trailingActions
    }
}

/**
 * Shows [actions] in place of the screen's while composed (used by T9 typing). [options], if
 * any, replace the screen's options for the Options key too. [trailingActions] stay at the right
 * edge in both bars.
 */
@Composable
fun PublishActionOverride(
    actions: List<SideAction>,
    options: List<SideAction> = emptyList(),
    trailingActions: List<SideAction> = emptyList()
) {
    val chrome = LocalChrome.current ?: return
    Publish(chrome, chrome.overrides) {
        it.actions = actions
        it.options = options
        it.trailingActions = trailingActions
    }
}

@Composable
private fun Publish(chrome: ChromeState, into: MutableList<ChromePublisher>, update: (ChromePublisher) -> Unit) {
    val publisher = remember { ChromePublisher() }
    DisposableEffect(chrome, publisher) {
        // Filled before it's attached: an attached publisher with no title or actions yet would
        // briefly read as "this screen has an empty bar" and start the wrong animation.
        update(publisher)
        into.add(publisher)
        chrome.changed()
        onDispose {
            into.remove(publisher)
            chrome.detached(publisher)
            chrome.changed()
        }
    }
    SideEffect {
        update(publisher)
        chrome.changed()
    }
}
