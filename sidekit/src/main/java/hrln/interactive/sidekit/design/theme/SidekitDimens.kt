package hrln.interactive.sidekit.design.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * SideKit spacing tokens. The first five are Figma variables in the `spacing/` collection;
 * the rest are measured from the component sheets (Item 62:950, Action Button Frame 62:148,
 * Header frame 62:898) because Figma has no variables for them.
 *
 * All values are in canvas units: 1.dp == 1 Figma px on the 480-wide Sidephone frame; the
 * canvas grows taller on other keypad phones (see [hrln.interactive.sidekit.design.canvas.SidekitCanvas]).
 */
@Immutable
data class SidekitSpacing(
    // Figma variables
    val pagePadding: Dp = 10.dp,
    val pageGap: Dp = 10.dp,
    val itemOuterGap: Dp = 3.dp,
    val actionButtonGap: Dp = 10.dp,
    val actionButtonPadding: Dp = 34.dp,
    // Measured from components
    val itemPadding: Dp = 30.dp,
    val itemContentGap: Dp = 14.dp,
    /** Space above the header title. One title line with a small inset above it. */
    val headerPaddingTop: Dp = 4.dp,
    val headerHeight: Dp = 65.dp,
    val itemHeight: Dp = 104.dp,
    /** Height of the compact list rows used by settings and file lists. */
    val compactRowHeight: Dp = 74.dp,
    val iconSize: Dp = 40.dp,
    val tileIconSize: Dp = 44.dp
) {
    /**
     * The action bar used to be a theme size here. It now follows the input mode, because a
     * keypad cannot use a finger-sized button: read [hrln.interactive.sidekit.design.action.LocalActionBarHeight]
     * in composition instead. This stays only so a screen built against the old token keeps
     * compiling; it reports the touch height and is not what the bar draws.
     */
    @Deprecated(
        "The bar height follows the input mode now; read LocalActionBarHeight in composition.",
        ReplaceWith("LocalActionBarHeight")
    )
    val actionBarHeight: Dp get() = 100.dp

    companion object {
        /**
         * Compact chrome is the only layout: the header is one title line (61) with a 4 dp inset
         * above it, 24 less than the Figma mock. Kept as an alias so callers compiling against
         * the old preset do not break; it is the same object as a default [SidekitSpacing].
         */
        @Deprecated("Compact layout is the default now; use SidekitSpacing().", ReplaceWith("SidekitSpacing()"))
        val Compact: SidekitSpacing = SidekitSpacing()
    }
}

@Immutable
data class SidekitShapes(
    val item: RoundedCornerShape = RoundedCornerShape(36.dp),
    val actionButton: RoundedCornerShape = RoundedCornerShape(48.dp),
    val control: RoundedCornerShape = RoundedCornerShape(12.dp),
    /**
     * Artwork inside a list item. 24 on a 68 thumbnail keeps roughly the item's 36:104 corner
     * ratio, so the cover follows the row without turning into a circle.
     */
    val artwork: RoundedCornerShape = RoundedCornerShape(24.dp)
)
