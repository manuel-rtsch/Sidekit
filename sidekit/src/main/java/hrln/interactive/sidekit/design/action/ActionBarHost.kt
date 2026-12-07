package hrln.interactive.sidekit.design.action

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import hrln.interactive.sidekit.design.components.SidekitIconImage
import hrln.interactive.sidekit.design.confirmHapticConstant
import hrln.interactive.sidekit.design.motion.SidekitMotion
import hrln.interactive.sidekit.design.rejectHapticConstant
import hrln.interactive.sidekit.design.theme.SidekitIndication
import hrln.interactive.sidekit.design.theme.SidekitTheme
import hrln.interactive.sidekit.design.theme.contentColorFor
import hrln.interactive.sidekit.design.theme.drawFocusRing
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One rendered button. Survives across action changes for as long as its key does, so its
 * animations can be retargeted rather than restarted.
 */
@Stable
internal class ActionSlot(
    action: SideAction,
    present: Boolean,
    initialPlacement: ActionPlacement = ActionPlacement.Leading
) {
    /** The action this button currently shows. Changes when a different action takes it over. */
    var key: String = action.key
    var action: SideAction by mutableStateOf(action, referentialEqualityPolicy())
        private set

    /** Which side of the bar this slot belongs to. */
    var placement: ActionPlacement by mutableStateOf(initialPlacement)
        private set

    /** Content being swapped out, drawn under [action] until [contentProgress] reaches 1. */
    var previous: SideAction? by mutableStateOf(null)
        private set
    var removing: Boolean by mutableStateOf(false)

    val presence = Animatable(if (present) 1f else 0f)
    val squareness = Animatable(if (action.square) 1f else 0f)
    val weight = Animatable(action.weight)

    /**
     * Label swap progress, 0 (old label) to 1 (new). A plain float state rather than an Animatable
     * so it can be reset to 0 synchronously in [update]: otherwise the new label is drawn at full
     * strength for one frame before the swap begins.
     */
    var contentProgress by mutableFloatStateOf(1f)
        private set
    private var contentJob: Job? = null
    val press = Animatable(0f)

    /**
     * Focus target for this button. It lives with the slot rather than with the action, so a chain
     * of morphs keeps one attached node and [ChromeState.focusActionBar] can ask for a button by
     * key at any point in it.
     */
    val focusRequester = FocusRequester()

    /** Last settled content width, used to measure content while this slot merges away. */
    var contentMaxWidth: Int = 0

    /**
     * Whether the current label needs more room than the keypad bar gives it. Written by the
     * label's layout so the bar can ask the canvas for the tall height.
     */
    var needsRoom: Boolean = false

    /**
     * The newest action published for this button, for click handling. Can be newer than [action]:
     * a screen that recomposes rebuilds its actions with fresh handlers but the same look, and
     * swapping those into [action] would recompose the button (and, for one frame before
     * composition catches up, measure its label as stale) for nothing visible.
     */
    var latest: SideAction = action
        private set

    fun update(next: SideAction, nextPlacement: ActionPlacement, scope: CoroutineScope) {
        placement = nextPlacement
        latest = next
        val old = action
        if (old.sameLook(next)) return
        action = next
        if (!old.sameContent(next)) {
            previous = old
            contentProgress = 0f
            contentJob?.cancel()
            contentJob = scope.launch {
                animate(0f, 1f, animationSpec = SidekitMotion.content) { v, _ -> contentProgress = v }
                previous = null
            }
        }
        if (old.square != next.square) scope.launch { squareness.animateTo(if (next.square) 1f else 0f, SidekitMotion.morph) }
        if (old.weight != next.weight) scope.launch { weight.animateTo(next.weight, SidekitMotion.morph) }
    }
}

@Stable
internal class ActionBarModel {
    val slots = mutableStateListOf<ActionSlot>()
    val shown = Animatable(0f)
    private var hideJob: Job? = null
    private var synced: ActionBarSpec? = null

    /** Key of the button the user last pressed; its action's successor takes this very button. */
    var lastPressed: String? = null

    fun sync(target: ActionBarSpec, scope: CoroutineScope) {
        // The state builds a fresh spec wrapper on every read; the lists are the stable part.
        // Comparing them referentially keeps a normal recomposition from reconciling the whole bar.
        if (target.leading === synced?.leading && target.trailing === synced?.trailing) return
        synced = target
        reconcile(target, scope)
    }

    fun reconcile(target: ActionBarSpec, scope: CoroutineScope) {
        val targets = target.targets()
        if (targets.isEmpty()) {
            if (slots.isEmpty() || hideJob?.isActive == true) return
            // Slide the last actions away as they are; morphing them to nothing would read as a bug.
            hideJob = scope.launch {
                shown.animateTo(0f, SidekitMotion.enter)
                slots.clear()
            }
            return
        }

        hideJob?.cancel()
        hideJob = null
        if (slots.isEmpty()) {
            // Arriving from no bar: build the final layout and slide it up whole.
            targets.forEach { slots.add(ActionSlot(it.action, present = true, initialPlacement = it.placement)) }
            scope.launch { shown.animateTo(1f, SidekitMotion.enter) }
            return
        }
        if (shown.targetValue < 1f || shown.value < 1f) scope.launch { shown.animateTo(1f, SidekitMotion.enter) }

        val keys = HashSet<String>(targets.size * 2)
        targets.forEach { keys.add(it.action.key) }

        // Buttons free to be taken over by actions with new keys: the one just pressed first (so
        // the button you tapped becomes the next screen's button), then the rest left to right.
        val free = ArrayList<ActionSlot>(slots.size)
        slots.filterTo(free) { it.key !in keys && !it.removing }
        lastPressed?.let { pressed ->
            val i = free.indexOfFirst { it.key == pressed }
            if (i > 0) free.add(0, free.removeAt(i))
        }
        lastPressed = null

        targets.forEachIndexed { i, targetAction ->
            val action = targetAction.action
            var slot = slots.firstOrNull { it.key == action.key }
            if (slot == null && free.isNotEmpty()) {
                slot = free.removeAt(0)
                slot.key = action.key
            }
            if (slot != null) {
                slot.removing = false
                slot.update(action, targetAction.placement, scope)
                if (slot.presence.targetValue != 1f || slot.presence.value != 1f) {
                    val s = slot
                    scope.launch { s.presence.animateTo(1f, SidekitMotion.morph) }
                }
            } else {
                // More actions than buttons: split a new one out next to its neighbour.
                val created = ActionSlot(action, present = false, initialPlacement = targetAction.placement)
                val prevKey = if (i == 0) null else targets[i - 1].action.key
                val index = if (prevKey == null) 0 else slots.indexOfFirst { it.key == prevKey } + 1
                slots.add(index.coerceIn(0, slots.size), created)
                scope.launch { created.presence.animateTo(1f, SidekitMotion.morph) }
            }
        }

        // Fewer actions than buttons: the surplus merge into their neighbours.
        for (slot in free) {
            slot.removing = true
            scope.launch {
                slot.presence.animateTo(0f, SidekitMotion.morph)
                if (slot.removing) slots.remove(slot)
            }
        }

        // Existing keys can stay in the bar while their target order changes (for example when the
        // launcher dock is reordered). Move those slots to the requested order; removing slots stay
        // where they are and fade out, so they do not block the final positions.
        alignSlotsToTarget(slots, targets)
    }
}

/** Places slots carrying target keys in target order, leaving surplus slots to fade out. */
internal fun alignSlotsToTarget(slots: MutableList<ActionSlot>, target: List<ActionTarget>) {
    target.forEachIndexed { index, action ->
        val current = slots.indexOfFirst { it.key == action.action.key }
        if (current >= 0 && current != index) slots.add(index, slots.removeAt(current))
    }
}

/**
 * Renders the shared action bar.
 *
 * Performance notes, because this is on screen in every app:
 * - Every animated value (widths, gaps, slide, press squash, label swap) is read in the layout
 *   or draw phase, never in composition. A morph re-runs one measure pass and a few draw calls
 *   per frame; it recomposes nothing.
 * - Labels are measured against the slot's *target* width, which is constant for the whole
 *   morph, so text is shaped once per change rather than every frame while the button grows.
 * - Alpha uses [CompositingStrategy.ModulateAlpha] so fading content never allocates an
 *   offscreen buffer.
 */
@Composable
internal fun ActionBarHost(state: ChromeState, modifier: Modifier = Modifier) {
    val model = remember { ActionBarModel() }
    val scope = rememberCoroutineScope()
    // A wrapped label needs the taller bar: its slots are wider there and it keeps the leading a
    // two-row label was designed for. Report once per change, and clear the request when the bar
    // leaves so a prompt cannot leave the next screen's bar grown.
    val room = LocalActionBarRoom.current
    val barKey = remember { Any() }
    val roomRequested = remember { booleanArrayOf(false) }
    DisposableEffect(room, barKey) {
        onDispose { room.request(barKey, false) }
    }
    // Publishers notify synchronously (same frame as the screen's recomposition); the SideEffect
    // is a backstop for changes that arrive without a notification. Both are idempotent.
    DisposableEffect(state, model) {
        state.onChange = { if (state.hasOwner) model.sync(state.bar, scope) }
        onDispose { state.onChange = null }
    }
    val target = state.bar
    val owned = state.hasOwner
    // Frame-by-frame during a height transition. The read happens in the layout phase (below), so a
    // 250 ms growth re-lays out the bar and nothing else: no recomposition, and the page keeps the
    // band it reserved.
    val visibleHeight = LocalActionBarVisibleHeight.current
    val settledHeight = LocalActionBarHeight.current
    val density = LocalDensity.current
    SideEffect { if (owned) model.sync(target, scope) }
    // The bar reports its own focus so a typing strip knows the cursor moved into its buttons
    // rather than off the field. A bar that leaves with the cursor must clear the flag.
    DisposableEffect(state) {
        onDispose { state.setBarFocused(false) }
    }

    // A notice owns the bar for a short, fixed time. The timer lives here rather than in each
    // screen so every app gets the same duration and the bar always comes back.
    val autoDismiss = target.actions().firstOrNull { it.autoDismissMs != null }
    val latestAutoDismiss by rememberUpdatedState(autoDismiss)
    LaunchedEffect(autoDismiss?.key, autoDismiss?.label, autoDismiss?.autoDismissMs) {
        val action = latestAutoDismiss ?: return@LaunchedEffect
        val delayMs = action.autoDismissMs ?: return@LaunchedEffect
        delay(delayMs)
        latestAutoDismiss?.onClick?.invoke()
    }

    if (model.slots.isEmpty()) return

    // Every button carries its own requester, so a caller can ask for one by key. Without a key
    // the first visible button takes focus, which is what the Options hold wants.
    val inputMode = LocalInputModeManager.current
    val focusByKey = remember(model, inputMode) {
        { key: String? ->
            // A cursor is only meaningful with a keypad, and asking for one is not free: entering
            // the keyboard input mode leaves Android's touch mode, which flips the whole app —
            // the header's Options button disappears and the bar shrinks — under the finger that
            // just opened a prompt. A touch-initiated bar therefore gets no cursor and stays in
            // touch mode; the first key press moves focus in (see revealFocusOnKeys).
            inputMode.inputMode != InputMode.Touch && run {
                // A clickable button is Focusability.SystemDefined, so it cannot take focus while
                // Compose still thinks the last input was a touch. requestInputMode(Keyboard)
                // leaves Android's touch mode first, then the focus request can land.
                inputMode.requestInputMode(InputMode.Keyboard)
                val target = model.slots.firstOrNull { !it.removing && (key == null || it.key == key) }
                // The slot may be known but not yet composed (the bar morphs a frame late).
                target != null && runCatching { target.focusRequester.requestFocus() }.getOrDefault(false)
            }
        }
    }
    DisposableEffect(state, focusByKey) {
        state.registerActionBarFocus(focusByKey)
        onDispose { state.unregisterActionBarFocus(focusByKey) }
    }
    // The Options key asks for the first option to take the cursor. The request waits for this
    // effect so the option buttons exist: toggling from a screen with no bar built them in the
    // same frame, and an immediate request would find nothing to focus.
    LaunchedEffect(state.barFocusRequests) {
        // The bar may already have been dismissed (a quick Back) before this effect ran.
        if (state.barFocusRequests == 0 || !state.optionsOpen) return@LaunchedEffect
        focusByKey(state.consumeBarFocusRequest())
    }

    val spacing = SidekitTheme.spacing
    val gapPx = with(LocalDensity.current) { spacing.actionButtonGap.toPx() }
    // Labels may reach into the button's generous side padding; only this margin is sacred.
    val edgePx = with(LocalDensity.current) { LABEL_EDGE.toPx() }
    val iconPx = with(LocalDensity.current) { spacing.iconSize.roundToPx() }
    val slots = model.slots

    Layout(
        contents = listOf(
            {
                slots.forEachIndexed { index, slot ->
                    key(slot) { SlotSurface(slot, model, slot.focusRequester) }
                }
            },
            { slots.forEach { slot -> key(slot) { SlotContent(slot) } } }
        ),
        modifier = modifier
            .fillMaxWidth()
            .then(
                remember(visibleHeight, settledHeight, density) {
                    Modifier.layout { measurable, constraints ->
                        val height = with(density) { (visibleHeight?.value ?: settledHeight).roundToPx() }
                        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    }
                }
            )
            .onFocusChanged { state.setBarFocused(it.hasFocus) }
            // The bar is drawn over the content, so the geometric Up search from a bar button
            // has nothing reliable to find (especially once the list has scrolled). Hand Up
            // back to the content explicitly instead. Only keys inside the bar reach this.
            .onPreviewKeyEvent { event ->
                event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && state.restoreContentFocus()
            }
            .graphicsLayer {
                // Slide only: no alpha, so no offscreen layer for the whole bar.
                translationY = (1f - model.shown.value) * (size.height + spacing.pagePadding.toPx())
            }
    ) { (surfaces, contents), constraints ->
        val n = min(slots.size, min(surfaces.size, contents.size))
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val widths = FloatArray(n)
        val gaps = FloatArray(n)
        val targets = FloatArray(n)
        layoutSlots(slots, n, width, height, gapPx, widths, gaps, settled = false)
        layoutSlots(slots, n, width, height, gapPx, targets, null, settled = true)

        val surfacePlaceables = Array(n) { i ->
            val w = widths[i].roundToInt().coerceAtLeast(0)
            surfaces[i].measure(Constraints.fixed(w, height))
        }
        val contentPlaceables = Array(n) { i ->
            val slot = slots[i]
            if (!slot.removing) slot.contentMaxWidth = (targets[i] - 2 * edgePx).roundToInt().coerceAtLeast(iconPx)
            // Sized to the slot so its layer can clip to it. The labels inside are measured against
            // contentMaxWidth (see fitToSlot), not this width, so they are not re-shaped per frame.
            contents[i].measure(Constraints.fixed(widths[i].roundToInt().coerceAtLeast(0), height))
        }

        // Labels have settled on their settled widths by now. Ask for the roomier bar when a
        // visible label does not fit the keypad height; the canvas ignores the request in touch
        // mode or with adaptivity off.
        var needsRoom = false
        for (i in 0 until n) {
            if (!slots[i].removing && slots[i].needsRoom) {
                needsRoom = true
                break
            }
        }
        if (needsRoom != roomRequested[0]) {
            roomRequested[0] = needsRoom
            room.request(barKey, needsRoom)
        }

        layout(width, height) {
            var x = 0f
            for (i in 0 until n) {
                x += gaps[i]
                val slot = slots[i]
                val left = x.roundToInt()
                surfacePlaceables[i].place(left, 0)
                contentPlaceables[i].placeWithLayer(left, 0) {
                    val s = 1f - PRESS_SCALE * slot.press.value
                    scaleX = s
                    scaleY = s
                }
                x += widths[i]
            }
        }
    }
}

private const val PRESS_SCALE = 0.04f

/**
 * Splits [width] between [n] slots. Square slots demand `height * presence`; flexible slots share
 * what's left by `weight * presence`. Squareness blends the two so a button can turn from wide to
 * square continuously.
 *
 * The gap before slot i is `gap * min(p_i, max(p_0..p_{i-1}))`: a slot appearing at either end or
 * in the middle brings exactly one gap with it, and one merging away takes exactly one with it.
 */
internal fun layoutSlots(
    slots: List<ActionSlot>,
    n: Int,
    width: Int,
    height: Int,
    gapPx: Float,
    outWidths: FloatArray,
    outGaps: FloatArray?,
    settled: Boolean
) {
    var gapTotal = 0f
    var fixedTotal = 0f
    var flexTotal = 0f
    var maxBefore = 0f
    // First pass stores each slot's flexible demand in outWidths; second pass resolves widths.
    val fixed = FloatArray(n)
    for (i in 0 until n) {
        val slot = slots[i]
        val presence: Float
        val squareness: Float
        val weight: Float
        if (settled) {
            presence = if (slot.removing) 0f else 1f
            squareness = if (slot.action.square) 1f else 0f
            weight = slot.action.weight
        } else {
            presence = slot.presence.value.coerceIn(0f, 1f)
            squareness = slot.squareness.value.coerceIn(0f, 1f)
            weight = slot.weight.value.coerceAtLeast(0f)
        }
        val gap = if (i == 0) 0f else gapPx * min(presence, maxBefore)
        outGaps?.set(i, gap)
        gapTotal += gap
        maxBefore = max(maxBefore, presence)
        fixed[i] = height * presence * squareness
        fixedTotal += fixed[i]
        outWidths[i] = weight * presence * (1f - squareness)
        flexTotal += outWidths[i]
    }
    val remaining = (width - gapTotal - fixedTotal).coerceAtLeast(0f)
    for (i in 0 until n) {
        outWidths[i] = fixed[i] + if (flexTotal > 0f) remaining * outWidths[i] / flexTotal else 0f
    }
    // No flexible slot absorbed the leftover width. If a trailing zone exists, that space belongs
    // between the zones, which pins the trailing group to the right edge. With no trailing zone
    // the bar stays left-aligned, as before.
    if (flexTotal <= 0f && outGaps != null) {
        val firstTrailing = (0 until n).firstOrNull {
            !slots[it].removing && slots[it].placement == ActionPlacement.Trailing
        }
        if (firstTrailing != null) outGaps[firstTrailing] += remaining
    }
}

@Composable
private fun SlotSurface(slot: ActionSlot, model: ActionBarModel, focusRequester: FocusRequester?) {
    val colors = SidekitTheme.colors
    val shape = SidekitTheme.shapes.actionButton
    val color by animateColorAsState(slot.action.tone.color(colors), SidekitMotion.tone, label = "actionTone")
    val interaction = remember { MutableInteractionSource() }
    val view = LocalView.current

    // D-pad focus: the same ring as every other SideKit surface, following the button's shape.
    val focus = remember { Animatable(0f) }
    LaunchedEffect(interaction) {
        interaction.interactions.collect {
            when (it) {
                is PressInteraction.Press -> launch { slot.press.animateTo(1f, SidekitMotion.press) }
                is PressInteraction.Release, is PressInteraction.Cancel -> launch { slot.press.animateTo(0f, SidekitMotion.press) }
                is FocusInteraction.Focus -> launch { focus.animateTo(1f, tween(SidekitIndication.FOCUS_MS)) }
                is FocusInteraction.Unfocus -> launch { focus.animateTo(0f, tween(SidekitIndication.FOCUS_MS)) }
            }
        }
    }

    val action = slot.action
    Box(
        Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .graphicsLayer {
                val s = 1f - PRESS_SCALE * slot.press.value
                scaleX = s
                scaleY = s
            }
            .drawWithCache {
                // Rebuilt only when the size changes; the colour is read at draw time.
                val outline = shape.createOutline(size, layoutDirection, this)
                val ringRadius = ACTION_RADIUS.toPx()
                onDrawWithContent {
                    drawOutline(outline, color)
                    drawContent()
                    val f = focus.value
                    if (f > 0f) drawFocusRing(f, cornerRadius = ringRadius)
                }
            }
            .semantics { action.description?.let { contentDescription = it } }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = !slot.removing,
                role = Role.Button,
                onClickLabel = action.description
            ) {
                view.performHapticFeedback(
                    when (slot.action.tone) {
                        ActionTone.Secondary -> confirmHapticConstant()
                        ActionTone.Destructive -> rejectHapticConstant()
                        else -> HapticFeedbackConstants.VIRTUAL_KEY
                    }
                )
                model.lastPressed = slot.key
                slot.latest.onClick()
            }
    )
}

@Composable
private fun SlotContent(slot: ActionSlot) {
    val distance = with(LocalDensity.current) { CONTENT_TRAVEL.toPx() }
    // Labels are measured against the tall bar whatever the bar's current height, so the text is
    // shaped once per content change instead of once per animation frame; a label that would need
    // more than the tall bar has already asked for it (see ActionBarRoom).
    val labelRoom = with(LocalDensity.current) { ActionBarHeightTouch.roundToPx() }
    // Labels slide in and out of the button's edges rather than over its neighbours. A canvas
    // clipRect: cheaper than an outline clip and honoured by every renderer.
    Box(Modifier.drawWithContent { clipRect { this@drawWithContent.drawContent() } }, contentAlignment = Alignment.Center) {
        val previous = slot.previous
        val current = slot.action
        // Progress is read at draw time and changes immediately; these labels only change when this
        // recomposes. Until then, draw what is composed at rest rather than mid-swap.
        val stale = { slot.action !== current || slot.previous !== previous }
        if (previous != null) {
            ActionContent(
                previous,
                // The outgoing label keeps its natural width (measured once, unbounded) instead of
                // being re-ellipsized to fit the slot it's leaving.
                Modifier.wrapContentWidth(unbounded = true).graphicsLayer {
                    val p = if (stale()) 1f else slot.contentProgress
                    alpha = (1f - p / LABEL_HANDOFF).coerceIn(0f, 1f)
                    applyTravel(current.motion, -p, distance)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
            )
        }
        ActionContent(
            current,
            Modifier.fitToSlot(slot, distance, current, previous != null, stale, labelRoom),
            onNeedsRoom = { slot.needsRoom = it }
        )
    }
}

/**
 * Measures the label against the slot's settled width ([ActionSlot.contentMaxWidth], constant for
 * a whole morph, so the text is shaped once) and fades it with the room it actually has, so a
 * button that is still growing or already shrinking never shows a squashed label.
 */
private fun Modifier.fitToSlot(
    slot: ActionSlot,
    distance: Float,
    shown: SideAction,
    hasPrevious: Boolean,
    stale: () -> Boolean,
    labelRoom: Int
) = layout { measurable, constraints ->
    // A stale label (see SlotContent) belongs to the old layout: keep its natural width rather than
    // ellipsizing it to the new one for a frame.
    val maxWidth = if (stale()) Constraints.Infinity else slot.contentMaxWidth.coerceAtLeast(0)
    val placeable = measurable.measure(
        Constraints(maxWidth = maxWidth, maxHeight = maxOf(constraints.maxHeight, labelRoom))
    )
    val w = constraints.maxWidth
    layout(w, placeable.height) {
        placeable.placeWithLayer((w - placeable.width) / 2, 0) {
            val p = if (stale()) 1f else slot.contentProgress
            val cw = placeable.width
            // 0 until the label fits inside the button, 1 once it clears the edge margin.
            // Measured against the margin rather than the full padding, since labels may extend
            // into the padding and would otherwise stay permanently faded.
            val fit = ((w - cw) / (2f * LABEL_EDGE.toPx()).coerceAtLeast(1f)).coerceIn(0f, 1f)
            // The incoming label waits for the outgoing one to clear (see LABEL_HANDOFF).
            val incoming = if (!hasPrevious) p else (p - LABEL_HANDOFF) / (1f - LABEL_HANDOFF)
            alpha = incoming.coerceIn(0f, 1f) * fit
            applyTravel(shown.motion, 1f - p, distance)
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
    }
}

private val CONTENT_TRAVEL = 56.dp

/** Smallest gap kept between a label and the button's outer edge. */
private val LABEL_EDGE = 8.dp

/** Fraction of a label swap spent fading the old label before the new one appears. */
private const val LABEL_HANDOFF = 0.3f

/** [t] is 1 at the entry position and 0 at rest; negative for the exit side. */
private fun GraphicsLayerScope.applyTravel(motion: ActionMotion, t: Float, distance: Float) {
    when (motion) {
        ActionMotion.Forward -> translationX = t * distance

        ActionMotion.Back -> translationX = -t * distance

        ActionMotion.Up -> translationY = t * distance * 0.7f

        ActionMotion.None -> {
            val s = 1f - 0.25f * abs(t)
            scaleX = s
            scaleY = s
        }
    }
}

/**
 * An action label that wraps onto a second row rather than truncating. A single line keeps the
 * action's own type size ([style]); a wrapped label steps down one notch ([wrappedStyle], body
 * to label, label to caption) so two rows still fit the fixed bar with padding instead of filling
 * it edge to edge, and uses a tighter leading.
 *
 * A label that still does not fit two rows is scaled down in small steps (down to
 * [MIN_WRAPPED_LABEL_SCALE]) before it is shortened, so long labels give up type size only when
 * there is no other way to keep them whole. The final fallback cuts at a word boundary whenever
 * that still shows most of the message; otherwise the standard end-of-line ellipsis keeps more
 * of it. The bar height itself never changes: two rows fit because their leading is tighter.
 *
 * The layout is only as wide as its widest line ([tightWidth]), not the space it was allowed. A
 * wrapped label therefore keeps its icon beside it and the pair stays centred in the button; if
 * the layout kept the full allowance, a short two-word label would leave a void between icon and
 * text and push both towards the button's edges.
 *
 * Measurement happens in the layout phase against the slot's settled width, which is constant for
 * a whole morph, so text is shaped once per content change rather than every frame. The result is
 * drawn through a shared [rememberTextMeasurer] cache.
 */
@Composable
private fun ActionLabel(
    text: String,
    style: TextStyle,
    wrappedStyle: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    onNeedsRoom: ((Boolean) -> Unit)? = null
) {
    // A wrapped label may measure a handful of candidate scales while it settles; keep them all
    // cached so a morph re-uses the shaped text instead of shaping it every frame.
    val measurer = rememberTextMeasurer(cacheSize = 24)
    val labelStyle = remember(style, color) { style.copy(color = color, textAlign = TextAlign.Center) }
    val wrappedLabelStyle = remember(wrappedStyle, color) { wrappedStyle.copy(color = color, textAlign = TextAlign.Center) }
    var drawn by remember { mutableStateOf<TextLayoutResult?>(null) }
    val keypadHeight = with(LocalDensity.current) { ActionBarHeightKeypad.roundToPx() }
    val reportedRoom = remember { booleanArrayOf(false) }
    Layout(
        content = {},
        modifier = modifier.drawWithContent {
            drawContent()
            drawn?.let { result ->
                // The paragraph is laid out across the full allowance and centred inside it. The
                // label itself is only as wide as its widest line, so shift the paragraph to
                // keep that tight box centred on the text.
                drawText(result, topLeft = Offset((size.width - result.size.width) / 2f, 0f))
            }
        }
    ) { _, constraints ->
        val bounds = Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)
        val result = measureActionLabel(measurer, text, labelStyle, wrappedLabelStyle, bounds)
        drawn = result
        if (onNeedsRoom != null) {
            // Decide against the keypad bar, even when the bar is already tall: the tall bar gives a
            // flexible label no more width (its square neighbours take more), so a label that needs
            // two rows at the keypad height still needs them here. Probing at the current height
            // instead would see the label fit once tall and shrink back, only to clip again.
            val probeBounds = bounds.copy(maxHeight = min(bounds.maxHeight, keypadHeight))
            val probe = measurer.measure(text, labelStyle, overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = probeBounds)
            val needsRoom = probe.hasVisualOverflow || probe.lineCount > 1
            if (needsRoom != reportedRoom[0]) {
                reportedRoom[0] = needsRoom
                onNeedsRoom(needsRoom)
            }
        }
        val width = result.tightWidth().coerceAtMost(constraints.maxWidth)
        layout(width, result.size.height) {}
    }
}

/** Wrapped labels use a tighter leading than single-line text so two rows fit a fixed bar. */
private const val TWO_LINE_LEADING = 1.15f

/** How far a label may shrink to stay on two rows before it is shortened instead. */
private const val MIN_WRAPPED_LABEL_SCALE = 0.8f

/** Each shrink step is small enough to stay close to the action's real type size. */
private const val LABEL_SCALE_STEP = 0.04f

private fun measureActionLabel(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    wrappedStyle: TextStyle,
    bounds: Constraints
): TextLayoutResult {
    val single = measurer.measure(text, style, overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = bounds)
    if (single.lineCount <= 1) return single

    // A single line keeps the action's own type size; a wrapped second row steps down one notch
    // ([wrappedStyle]) so both rows fit the fixed bar with padding instead of filling it edge to
    // edge, and uses a tighter leading.
    val wrappedLeading = wrappedStyle.copy(lineHeight = wrappedStyle.fontSize * TWO_LINE_LEADING)
    val wrapped = measurer.measure(text, wrappedLeading, overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = bounds)
    if (!wrapped.hasVisualOverflow && wrapped.breaksOnlyBetweenWords(text)) return wrapped

    // Wrapping must not cut a word in half just because the icon left the line a little narrow
    // ("Rearrang / e order"). Shrink in small steps until the text both fits two rows and breaks
    // between words. Only when that is impossible is the label cut.
    var smallestFit: TextLayoutResult? = if (!wrapped.hasVisualOverflow) wrapped else null
    var scale = 1f - LABEL_SCALE_STEP
    while (scale >= MIN_WRAPPED_LABEL_SCALE) {
        val candidate = measurer.measure(
            text,
            wrappedLeading.scaled(scale),
            overflow = TextOverflow.Ellipsis,
            maxLines = 2,
            constraints = bounds
        )
        if (!candidate.hasVisualOverflow) {
            if (candidate.breaksOnlyBetweenWords(text)) return candidate
            // A single word wider than the button still has to split somewhere. Keep the
            // smallest readable version of it rather than giving up on the two rows.
            smallestFit = candidate
        }
        scale -= LABEL_SCALE_STEP
    }
    smallestFit?.let { return it }

    // Shrinking cannot make it fit at all: stay at the wrapped size and cut once, so the button
    // does not lose both size and words.
    return shortestUsefulCut(measurer, text, wrappedLeading, bounds)
}

/** True when every line break in [text] falls on whitespace rather than inside a word. */
private fun TextLayoutResult.breaksOnlyBetweenWords(text: String): Boolean {
    for (line in 0 until lineCount - 1) {
        val end = getLineEnd(line, visibleEnd = true)
        if (end <= 0 || end >= text.length) continue
        val before = text[end - 1]
        val after = text[end]
        if (!before.isWhitespace() && !after.isWhitespace() && before != '-') return false
    }
    return true
}

private fun TextStyle.scaled(scale: Float): TextStyle = copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)

/**
 * Cuts an overlong label once. A word-boundary cut is cleaner, but if it would hide most of the
 * message ("Open…") the standard end-of-line ellipsis keeps far more of it ("Open notificatio…").
 */
private fun shortestUsefulCut(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    bounds: Constraints
): TextLayoutResult {
    val midWord = measurer.measure(text, style, overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = bounds)
    val words = text.trim().split(WHITESPACE)
    if (words.size <= 1) return midWord

    var low = 1
    var high = words.size - 1
    var bestWords = 0
    var best: TextLayoutResult? = null
    while (low <= high) {
        val count = (low + high) / 2
        val candidate = words.take(count).joinToString(" ") + "…"
        val measured = measurer.measure(candidate, style, overflow = TextOverflow.Clip, maxLines = 2, constraints = bounds)
        if (!measured.hasVisualOverflow) {
            best = measured
            bestWords = count
            low = count + 1
        } else {
            high = count - 1
        }
    }
    val wordCut = best ?: return midWord
    // Keep the whole-word cut only when it preserves at least three quarters of what the
    // mid-word ellipsis would show.
    val midWordChars = midWord.visibleCharacters()
    val wordCutChars = text.trim().split(WHITESPACE).take(bestWords).sumOf { it.length }
    return if (midWordChars == 0 || wordCutChars * 4 >= midWordChars * 3) wordCut else midWord
}

/** Characters actually shown, excluding the ellipsis and trailing whitespace. */
private fun TextLayoutResult.visibleCharacters(): Int = if (lineCount == 0) 0 else getLineEnd(lineCount - 1, visibleEnd = true)

private val WHITESPACE = Regex("\\s+")

/**
 * The width of the widest drawn line. [TextLayoutResult.size] is the allowance handed to the
 * paragraph, which is the full column whenever the text has to wrap; using it as the label's
 * width is what pushed icons and short labels out to the button's edges.
 */
private fun TextLayoutResult.tightWidth(): Int {
    var tight = 0f
    for (line in 0 until lineCount) {
        val left = getLineLeft(line)
        val right = getLineRight(line)
        tight = max(tight, abs(right - left))
    }
    val width = ceil(tight).toInt()
    return if (width > 0) width else size.width
}

@Composable
private fun ActionContent(action: SideAction, modifier: Modifier, onNeedsRoom: ((Boolean) -> Unit)? = null) {
    val spacing = SidekitTheme.spacing
    // A slot that loses its label no longer needs the tall bar. Nothing measures text in that
    // case, so the flag has to be cleared here rather than by the label's own layout.
    if (action.label == null) onNeedsRoom?.invoke(false)
    val foreground = SidekitTheme.colors.contentColorFor(action.tone.color(SidekitTheme.colors))
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        // Action buttons keep their icons closer to the label than list rows do. With long
        // single-line labels the row fills the slot, and a list-sized gap makes the text look
        // detached from its icon.
        horizontalArrangement = Arrangement.spacedBy(
            if (action.dense) spacing.itemContentGap / 2 - 2.dp else spacing.itemContentGap - 4.dp
        )
    ) {
        val icon = action.icon
        val art = action.art
        if (art != null) art()
        if (icon != null && !action.iconAtEnd) SidekitIconImage(icon, tint = foreground)
        val label = action.label
        if (label != null) {
            val typography = SidekitTheme.typography
            ActionLabel(
                text = label,
                // A single-line label keeps the action's own size. If it wraps to a second row
                // the label steps down one notch ({caption} for dense, {label} otherwise) so the
                // two rows still fit the fixed bar with padding instead of filling it edge to
                // edge.
                style = if (action.dense) typography.label else typography.body,
                wrappedStyle = if (action.dense) typography.caption else typography.label,
                color = foreground,
                // Weighted so the icons are measured first and keep their space: otherwise a
                // full-width two-line label squeezes a trailing arrow down to nothing. `fill`
                // stays false so a wrapped label keeps its tight width and the icon sits beside
                // the text instead of at the far edge of the column.
                modifier = Modifier
                    .weight(1f, fill = false)
                    // Drawn text does not expose semantics on its own. Always expose the label as
                    // text so tests and accessibility can find the button by what it says, even
                    // when the action also has a content description.
                    .semantics { text = AnnotatedString(label) },
                onNeedsRoom = onNeedsRoom
            )
        }
        if (icon != null && action.iconAtEnd) SidekitIconImage(icon, tint = foreground)
    }
}

/** Corner radius of [hrln.interactive.sidekit.design.theme.SidekitShapes.actionButton], for its focus ring. */
private val ACTION_RADIUS = 48.dp
