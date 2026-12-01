package hrln.interactive.sidekit.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import hrln.interactive.sidekit.design.action.ActionTone
import hrln.interactive.sidekit.design.action.SideAction
import hrln.interactive.sidekit.design.icons.SidekitIcon
import hrln.interactive.sidekit.design.theme.SidekitTheme
import hrln.interactive.sidekit.design.theme.contentColorFor

/**
 * The field the on-screen keyboard is typing into. The canvas keeps this while a text field is
 * focused and the IME is up, so it can replace the whole screen with one bar instead of letting
 * the screen's rows, title and action bar be squeezed under the keyboard.
 *
 * Only [SidekitTextField] publishes one; the bar edits the same [TextFieldState], so typing in it
 * is typing in the field the screen drew.
 */
@Stable
internal class TextEntry(
    val state: TextFieldState,
    val requestFocus: () -> Unit
) {
    var label: String? by mutableStateOf(null)
    var placeholder: String? by mutableStateOf(null)
    var textStyle: TextStyle by mutableStateOf(TextStyle.Default)
    var masked: Boolean by mutableStateOf(false)
    var singleLine: Boolean by mutableStateOf(false)
    var keyboardType: KeyboardType by mutableStateOf(KeyboardType.Text)
    var autoCorrectEnabled: Boolean? by mutableStateOf(null)
    var imeAction: ImeAction by mutableStateOf(ImeAction.Default)
    var onDone: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null
}

/** The canvas's record of the keyboard bar. */
@Stable
internal class TextEntryHostState {
    var active: TextEntry? by mutableStateOf(null)
        private set
    var expanded: Boolean by mutableStateOf(false)
        private set

    // Fields in composition order, so the rail can name the active field and step past it.
    private val fields = mutableStateListOf<TextEntry>()

    // A field whose bar was just finished must not take the bar straight back while the IME is
    // still animating away: focus restoration can hand the field its focus again for a frame.
    private var dismissed: TextEntry? = null

    val order: List<TextEntry> get() = fields

    fun register(entry: TextEntry) {
        if (!fields.contains(entry)) fields.add(entry)
    }

    fun unregister(entry: TextEntry) {
        fields.remove(entry)
        if (!expanded && active === entry) active = null
    }

    fun previous(entry: TextEntry): TextEntry? {
        val index = fields.indexOf(entry)
        return if (index > 0) fields[index - 1] else null
    }

    fun next(entry: TextEntry): TextEntry? {
        val index = fields.indexOf(entry)
        return if (index >= 0) fields.getOrNull(index + 1) else null
    }

    fun position(entry: TextEntry): Int = fields.indexOf(entry)

    fun activate(entry: TextEntry) {
        if (dismissed === entry) return
        if (active !== entry) active = entry
    }

    /**
     * A field hands the bar back when its focus leaves. While the bar is expanded it is the one
     * taking focus from the field, so the field stays the bar's subject.
     */
    fun deactivate(entry: TextEntry) {
        if (!expanded && active === entry) active = null
    }

    fun expand() {
        if (!expanded) expanded = true
    }

    fun collapse() {
        dismissed = active
        expanded = false
        active = null
    }

    fun clearDismissed() {
        dismissed = null
    }
}

internal val LocalTextEntryHost = staticCompositionLocalOf<TextEntryHostState?> { null }

internal const val TEXT_ENTRY_TAG = "sidekitTextEntry"
internal const val TEXT_ENTRY_FIELD_TAG = "sidekitTextEntryField"
internal const val TEXT_ENTRY_PREVIOUS_TAG = "sidekitTextEntryPrevious"
internal const val TEXT_ENTRY_NEXT_TAG = "sidekitTextEntryNext"
internal const val TEXT_ENTRY_PRIMARY_TAG = "sidekitTextEntryPrimary"

/**
 * The screen while the on-screen keyboard is up: only the focused field's bar at the top, over the
 * canvas's own background. It inherits the field's label, placeholder, text style and mask, and
 * writes to the field's [TextFieldState]. The IME's action key runs the field's Next / Done, so a
 * form still advances and submits without the screen's action bar.
 */
@Composable
internal fun TextEntryOverlay(
    host: TextEntryHostState,
    primaryAction: SideAction?,
    modifier: Modifier = Modifier
) {
    val entry = host.active ?: return
    if (!host.expanded) return
    val colors = SidekitTheme.colors
    val spacing = SidekitTheme.spacing
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    // Take the IME while the bar is up, and again whenever Next hands the bar a new field. The
    // field behind keeps no focus, so its own bar (T9) stays out of the way and the bar is the only
    // text target on the screen.
    LaunchedEffect(host.active, host.expanded) {
        if (host.expanded) focusRequester.requestFocus()
    }

    val finish = {
        entry.onDone?.invoke()
        keyboard?.hide()
        host.collapse()
        focusManager.clearFocus()
    }
    val runPrimary: () -> Unit = {
        val action = primaryAction
        if (action != null) {
            keyboard?.hide()
            host.collapse()
            focusManager.clearFocus()
            action.onClick()
        }
    }
    val runAction = {
        if (entry.imeAction == ImeAction.Next && entry.onNext != null) {
            // Hand focus back to the field first: the caller moves it on from where it was.
            entry.requestFocus()
            entry.onNext?.invoke()
        } else {
            finish()
        }
    }
    val fieldStyle = remember(entry.textStyle, colors.light) { entry.textStyle.copy(color = colors.light) }
    val placeholder = entry.placeholder
    val decoration: TextFieldDecorator = { field ->
        Box {
            if (placeholder != null && entry.state.text.isEmpty()) {
                SidekitText(placeholder, style = entry.textStyle, color = colors.surfaceA6)
            }
            field()
        }
    }
    val keyboardOptions = KeyboardOptions(
        autoCorrectEnabled = entry.autoCorrectEnabled,
        keyboardType = entry.keyboardType,
        showKeyboardOnFocus = true,
        imeAction = entry.imeAction
    )
    val keyboardAction = KeyboardActionHandler { runAction() }
    val fieldModifier = Modifier
        .fillMaxWidth()
        .focusRequester(focusRequester)
        .testTag(TEXT_ENTRY_FIELD_TAG)

    Box(
        modifier
            .fillMaxSize()
            .background(colors.surfaceA1)
            .testTag(TEXT_ENTRY_TAG)
            .padding(
                start = spacing.pagePadding,
                end = spacing.pagePadding,
                top = spacing.pagePadding
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SidekitCard(Modifier.fillMaxWidth(), color = colors.surfaceA3) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (entry.label != null) {
                        SidekitText(
                            entry.label!!,
                            style = SidekitTheme.typography.caption,
                            color = colors.surfaceA6
                        )
                    }
                    if (entry.masked) {
                        BasicSecureTextField(
                            state = entry.state,
                            modifier = fieldModifier,
                            textStyle = fieldStyle,
                            cursorBrush = SolidColor(colors.light),
                            keyboardOptions = keyboardOptions,
                            onKeyboardAction = keyboardAction,
                            decorator = decoration,
                            textObfuscationMode = TextObfuscationMode.RevealLastTyped
                        )
                    } else {
                        BasicTextField(
                            state = entry.state,
                            modifier = fieldModifier,
                            textStyle = fieldStyle,
                            cursorBrush = SolidColor(colors.light),
                            keyboardOptions = keyboardOptions,
                            onKeyboardAction = keyboardAction,
                            lineLimits = if (entry.singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(),
                            decorator = decoration
                        )
                    }
                }
            }
            FieldRail(host, entry, primaryAction, onPrimary = runPrimary)
        }
    }
}

/**
 * The one row under the bar. The form's fields are off-screen, so it still offers the way through
 * them and the screen's own main action (Sign in, Save). The rail stays top-anchored and compact:
 * the space below it is deliberate headroom for a taller keyboard.
 */
@Composable
private fun FieldRail(
    host: TextEntryHostState,
    entry: TextEntry,
    primaryAction: SideAction?,
    onPrimary: () -> Unit
) {
    val colors = SidekitTheme.colors
    val spacing = SidekitTheme.spacing
    val count = host.order.size
    val index = host.position(entry)
    val previous = host.previous(entry)
    val next = host.next(entry)
    // A lone field with no screen action has nothing to put in a rail; the IME already has Done.
    if (count <= 1 && primaryAction == null) return

    Row(
        Modifier
            .fillMaxWidth()
            .height(RAIL_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.actionButtonGap)
    ) {
        if (count > 1) {
            RailArrow(
                SidekitIcon.ArrowLeftAlt,
                "Previous field",
                TEXT_ENTRY_PREVIOUS_TAG,
                enabled = previous != null
            ) { previous?.requestFocus() }
            RailArrow(
                SidekitIcon.ArrowRightAlt,
                "Next field",
                TEXT_ENTRY_NEXT_TAG,
                enabled = next != null
            ) { next?.requestFocus() }
            if (index >= 0) {
                SidekitText(
                    "${index + 1} / $count",
                    style = SidekitTheme.typography.bodySmall,
                    color = colors.surfaceA6,
                    maxLines = 1
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (primaryAction != null) {
            RailPrimary(
                label = primaryAction.label!!,
                icon = primaryAction.icon,
                tone = primaryAction.tone,
                onClick = onPrimary
            )
        }
    }
}

@Composable
private fun RailArrow(
    icon: SidekitIcon,
    description: String,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = SidekitTheme.colors
    Box(
        Modifier
            .alpha(if (enabled) 1f else 0.35f)
            .size(RAIL_HEIGHT)
            .clip(SidekitTheme.shapes.item)
            .background(colors.surfaceA3)
            .then(
                if (enabled) {
                    Modifier.clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        SidekitIconImage(icon, contentDescription = description, size = 28.dp, tint = colors.light)
    }
}

@Composable
private fun RailPrimary(
    label: String,
    icon: SidekitIcon?,
    tone: ActionTone,
    onClick: () -> Unit
) {
    val colors = SidekitTheme.colors
    val background = tone.color(colors)
    Box(
        Modifier
            .height(RAIL_HEIGHT)
            .clip(SidekitTheme.shapes.actionButton)
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(TEXT_ENTRY_PRIMARY_TAG)
            .padding(horizontal = SidekitTheme.spacing.itemPadding / 2),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SidekitText(
                label,
                style = SidekitTheme.typography.body,
                color = colors.contentColorFor(background),
                maxLines = 1
            )
            if (icon != null) {
                SidekitIconImage(icon, size = 30.dp, tint = colors.contentColorFor(background))
            }
        }
    }
}

/** A button row, not a second action bar: the keyboard can grow before it reaches this. */
private val RAIL_HEIGHT = 52.dp
