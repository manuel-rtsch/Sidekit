package hrln.interactive.sidekit.design.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import hrln.interactive.sidekit.design.motion.BodyEntrance
import hrln.interactive.sidekit.design.motion.LocalBodyEntrance
import hrln.interactive.sidekit.design.theme.SidekitTheme

/**
 * The SideKit list fade. In every list mock each successive row steps down in opacity
 * (1.0, 0.8, 0.6, 0.4 ...) over the page background, so lower rows recede behind the
 * action bar. Alpha is a function of where the row sits in the viewport, so it updates
 * smoothly while scrolling.
 */
object ListFade {
    const val STEP = 0.2f
    const val MIN_ALPHA = 0.2f

    /** @param offsetPx row top relative to the list viewport. @param pitchPx row height plus gap. */
    fun alpha(offsetPx: Int, pitchPx: Int): Float {
        if (offsetPx <= 0 || pitchPx <= 0) return 1f
        val slot = offsetPx.toFloat() / pitchPx
        return (1f - STEP * slot).coerceIn(MIN_ALPHA, 1f)
    }
}

/**
 * Whether a scrolled [SidekitList] fades its first rows into the header. On by default; a host can
 * turn it off when it wants the list to meet the header at a hard edge.
 */
val LocalListHeaderFade = staticCompositionLocalOf { true }

/**
 * Applies [ListFade] to the item at [index] of the list driven by [state], plus the body's
 * staggered entrance (rows rise into place top first when a screen appears).
 *
 * Runs in the draw phase only (scrolling and the entrance never recompose rows). Rows are faded
 * with [CompositingStrategy.ModulateAlpha]: each draw call is tinted directly instead of rendering
 * the row to an offscreen buffer and blending it, which with ~5 faded rows on screen is the
 * difference between 5 extra full-row GPU passes per frame and none.
 */
@Composable
fun Modifier.listFade(state: LazyListState, index: Int): Modifier {
    val entrance = LocalBodyEntrance.current
    // A row holding D-pad focus is never faded: it is what OK will open.
    val focused = remember { mutableStateOf(false) }
    return onFocusChanged { focused.value = it.hasFocus }.graphicsLayer {
        val info = state.layoutInfo
        val visible = info.visibleItemsInfo
        // Visible items are contiguous and ordered, so look the row up directly instead of scanning.
        val first = visible.firstOrNull()?.index ?: 0
        val item = visible.getOrNull(index - first)?.takeIf { it.index == index }
        var a = 1f
        var slot = 0f
        if (item != null) {
            val pitch = item.size + info.mainAxisItemSpacing
            val offset = item.offset - info.viewportStartOffset
            a = ListFade.alpha(offset, pitch)
            slot = if (pitch > 0) offset.coerceAtLeast(0).toFloat() / pitch else 0f
        }
        if (entrance != null) {
            val p = entrance.row(slot)
            a *= p
            translationY = (1f - p) * BodyEntrance.RISE_DP.dp.toPx()
        }
        alpha = if (focused.value) maxOf(a, entrance?.row(slot) ?: 1f) else a
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** Vertical SideKit list: rows separated by `item-outer-gap`, with content padding from the scaffold. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SidekitList(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    /**
     * Whether focus scrolls the row into [FocusBand] here. A host that wants to sequence the
     * scroll (close the old row's gutter first, then glide) passes false and drives the list
     * itself; the queue is the only list that does.
     */
    focusScroll: Boolean = true,
    content: LazyListScope.() -> Unit
) {
    // Rows stagger their own entrance (see listFade), so the body shouldn't also fade as a block.
    LocalBodyEntrance.current?.listDriven = true
    val density = LocalDensity.current
    val spacing = SidekitTheme.spacing
    // While focus is in the action bar the list must not chase it: the bar is drawn over the
    // bottom of the list, and scrolling for it leaves Up with no stable row to return to.
    val hasFocus = remember { mutableStateOf(false) }
    val focusSpec = remember(contentPadding, density, spacing, hasFocus, focusScroll) {
        if (!focusScroll) {
            NoFocusScroll
        } else {
            with(density) {
                FocusBand(
                    top = contentPadding.calculateTopPadding().toPx(),
                    rowGap = spacing.itemOuterGap.toPx(),
                    hasFocus = { hasFocus.value }
                )
            }
        }
    }
    // Only after the list leaves the start: a list at rest already has a clean top edge.
    val scrolled = remember(state) {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 0 }
    }
    val headerFade = LocalListHeaderFade.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides focusSpec) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = modifier.fillMaxSize().onFocusChanged { hasFocus.value = it.hasFocus },
                state = state,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(spacing.itemOuterGap),
                content = content
            )
            if (headerFade && scrolled.value) {
                // The scaffold leaves pageGap between its header and the body. Reach up through it
                // so the shade starts under the header, then fades the first rows into the canvas.
                // It reaches out through the page padding as well, to the panel edges: its solid
                // end is the canvas colour, so over the bare margin it paints nothing, while a row
                // that overhangs the body — a queue row lifted for touch reorder scales to 1.02 —
                // would otherwise rise past the shade's edge still sharp.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .offset(y = -spacing.pageGap)
                        .height(LIST_TOP_FADE_HEIGHT)
                        .bleedBy(spacing.pagePadding)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    SidekitTheme.colors.surfaceA1,
                                    SidekitTheme.colors.surfaceA1.copy(alpha = 0f)
                                )
                            )
                        )
                )
            }
        }
    }
}

/** Height of the shade a scrolled list puts under the header. */
private val LIST_TOP_FADE_HEIGHT = 40.dp

/**
 * Paints [by] past the node's left and right edges without claiming the space: the node keeps the
 * width its parent gave it, and the overhang is drawn into the parent's padding. The shade uses it
 * to reach the panel edges, which the canvas clips, so the overhang can never leave the screen.
 * Drawing outside a node's bounds is not clipped by the layout it sits in, only by a container
 * that asks for it (the canvas, the panel).
 */
private fun Modifier.bleedBy(by: Dp): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val bleed = by.roundToPx()
    val wide = constraints.copy(
        minWidth = constraints.maxWidth + bleed * 2,
        maxWidth = constraints.maxWidth + bleed * 2
    )
    val placeable = measurable.measure(wide)
    layout(constraints.maxWidth, placeable.height) { placeable.place(-bleed, 0) }
}

/** Satisfies every bring-into-view request without moving the list. */
private object NoFocusScroll : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

/**
 * Where D-pad focus scrolls a list to: the focused row is kept in the second slot under the title,
 * so the row before it stays on screen in either direction. Moving through a long list scrolls it
 * a row at a time both ways, like a wheel menu.
 *
 * The row above is the point of the slot rather than a side effect of moving down: a focused row
 * that sits flush under the title has no context over it, and a list that only scrolls on the way
 * down keeps the cursor pinned at the very top edge after the user turns around. The first row of
 * a list cannot have anything above it; the scroll is clamped at the start, so it still sits flush.
 *
 * The slot is one item deep, measured from the item being brought into view rather than from the
 * `itemHeight` token: a list whose rows are shorter or taller than the token (an app that sizes
 * its own rows) still lands the row above flush with the top edge. Taking the token instead left
 * the difference between the token and the real row as a sliver of the previous row under the
 * title: 4 dp for a 97 dp row, 26 dp for a 78 dp one.
 */
internal class FocusBand(
    private val top: Float,
    /** Between rows; the slot below the title is one item plus this gap down. */
    private val rowGap: Float,
    private val hasFocus: () -> Boolean
) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (!hasFocus()) return 0f
        return offset - (top + size + rowGap)
    }
}
