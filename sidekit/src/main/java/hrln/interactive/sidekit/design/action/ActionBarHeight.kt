package hrln.interactive.sidekit.design.action

import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The action bar's height in touch mode. A tap target is finger-sized, so the bar keeps the
 * generous height even though it costs body space.
 */
val ActionBarHeightTouch = 100.dp

/**
 * The action bar's height in keypad mode. The D-pad reaches the bar without aiming, so a shorter
 * bar buys a row of body space and still fits a wrapped two-line label.
 */
val ActionBarHeightKeypad = 80.dp

/**
 * The height [ActionBarHost] draws and a screen reserves at the bottom, chosen by [SidekitCanvas]
 * from the window's touch state (and, when adaptive, from the bar's own content). It is the
 * visible button height, not the whole band: the canvas also keeps its `pagePadding` below the bar
 * and a `pageGap` above it, so the reserved band is 120 dp on touch and 100 dp on a keypad.
 *
 * The default is the touch height, so a preview or a test that draws the bar outside the canvas
 * gets the roomier of the two. Inside the canvas the value follows [android.view.View.isInTouchMode]
 * and flips in the same frame as the input that changed it, like the header's Options button.
 *
 * This is the *reserved* height, not the animated one: a grow reserves the tall band at once, a
 * shrink keeps the band until the bar has finished shrinking, so the page is laid out twice per
 * mode flip instead of once per animation frame. Only [ActionBarHost] reads the frame-by-frame
 * value, through [LocalActionBarVisibleHeight].
 */
val LocalActionBarHeight = compositionLocalOf { ActionBarHeightTouch }

/**
 * The bar's height while it animates towards [LocalActionBarHeight]. Published as a [State] rather
 * than a `Dp` so reading it costs only the bar's own composition; the canvas, the screens and the
 * scaffold never subscribe to it, and a 250 ms transition therefore does not re-run them per frame.
 * `null` (the default) means "not inside a canvas": use [LocalActionBarHeight].
 */
val LocalActionBarVisibleHeight = compositionLocalOf<State<Dp>?> { null }

/**
 * The height the canvas animates towards. Touch and an app that turned adaptivity off always get
 * the roomier bar; on a keypad the shorter bar is used until [needsRoom] says a label has wrapped
 * and needs the width and leading that only the tall bar gives back.
 */
internal fun actionBarTarget(touch: Boolean, adaptive: Boolean, needsRoom: Boolean): Dp =
    if (!adaptive || touch || needsRoom) ActionBarHeightTouch else ActionBarHeightKeypad

/**
 * Lets a bar ask the canvas for the roomier height while its labels need two rows.
 *
 * The question is asked against the *keypad* height, not the bar's current one. The short bar only
 * leaves 44 dp per line of body type, so a two-row label is cut to one ellipsized row instead of
 * wrapping. A label decides once (see `ActionBarHost`) and keeps asking while it needs the room,
 * so growing the bar cannot make it change its mind and shrink back in a frame loop. The request
 * is keyed because the options bar and a prompt can both be composed while one owns the strip.
 */
interface ActionBarRoom {
    fun request(key: Any, needsRoom: Boolean)

    /** The default outside a canvas: nothing listens, so a preview keeps a stable height. */
    object None : ActionBarRoom {
        override fun request(key: Any, needsRoom: Boolean) {}
    }
}

val LocalActionBarRoom = compositionLocalOf<ActionBarRoom> { ActionBarRoom.None }

/**
 * Overrides the window's touch state for previews and tests, which otherwise render whatever the
 * host window happens to be. `null` (the default) reads [android.view.View.isInTouchMode].
 */
val LocalTouchMode = compositionLocalOf<Boolean?> { null }
