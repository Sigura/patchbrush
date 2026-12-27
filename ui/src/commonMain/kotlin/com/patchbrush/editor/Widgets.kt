package com.patchbrush.editor

import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Approval
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.AutoFixNormal
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.HighlightAlt
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** For everything that can be clicked. */
fun Modifier.hand() = pointerHoverIcon(PointerIcon.Hand).focusRing()

/** Shows which control the keyboard acts on. */
fun Modifier.focusRing() = composed {
    var focused by remember { mutableStateOf(false) }
    val visible = focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val color = MaterialTheme.colorScheme.onSurface
    onFocusChanged { focused = it.isFocused }.drawWithContent {
        drawContent()
        if (!visible) return@drawWithContent
        val width = 2.dp.toPx()
        drawRoundRect(
            color, Offset(width / 2, width / 2), Size(size.width - width, size.height - width), CornerRadius(8.dp.toPx()), Stroke(width),
        )
    }
}

fun withKeys(label: String, shortcut: Shortcut?) = if (shortcut == null) label else "$label (${shortcut.keys})"

private const val TOOLTIP_DELAY_MS = 500L

/** Shows `text` while the mouse rests on the content. Touch shows none: Compare is held down, and a tooltip would end that. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Tip(text: String, content: @Composable () -> Unit) {
    val state = rememberTooltipState(isPersistent = true)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) {
        if (hovered) {
            delay(TOOLTIP_DELAY_MS)
            state.show()
        } else {
            state.dismiss()
        }
    }
    TooltipBox(
        TooltipDefaults.rememberPlainTooltipPositionProvider(), { PlainTooltip { Text(text) } }, state,
        Modifier.hoverable(interaction), focusable = false, enableUserInput = false, content = content,
    )
}

@Composable
fun TipIconButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shortcut: Shortcut? = null,
    interaction: MutableInteractionSource? = null,
    buttonModifier: Modifier = Modifier,
    onClick: () -> Unit,
) = Tip(withKeys(label, shortcut)) {
    IconButton(onClick, buttonModifier.hand(), enabled, interactionSource = interaction) { Icon(icon, label, modifier) }
}

val Tool.icon: ImageVector
    get() = when (this) {
        Tool.PAN -> Icons.Outlined.PanTool
        Tool.BRUSH -> Icons.Outlined.Brush
        Tool.LINE -> Icons.Outlined.HorizontalRule
        Tool.ERASER -> Icons.Outlined.AutoFixNormal
        Tool.WET -> Icons.Outlined.WaterDrop
        Tool.CLONE -> Icons.Outlined.Approval
        Tool.HEAL -> Icons.Outlined.Healing
        Tool.EYEDROPPER -> Icons.Outlined.Colorize
        Tool.CROP -> Icons.Outlined.Crop
        Tool.MOVE -> Icons.Outlined.OpenWith
        Tool.RECTANGLE -> Icons.Outlined.HighlightAlt
        Tool.LASSO -> Icons.Outlined.Gesture
        Tool.WAND -> Icons.Outlined.AutoFixHigh
    }

/** How often the key has repeated while it is held; 0 where the platform does not count. */
expect val KeyEvent.repeatCount: Int

/**
 * The arrows along a slider change it; the other two go on to the next control, which Material 1.4
 * no longer does, as it takes all four arrows. One press is 1%, or one unit of a longer range, and
 * a held key speeds up. `step`, when given, takes a press instead, with +1 or -1.
 */
fun Modifier.sliderKeys(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    upright: Boolean = false,
    step: ((Int) -> Unit)? = null,
    onChange: (Float) -> Unit,
) = composed {
    val focus = LocalFocusManager.current
    onPreviewKeyEvent { event ->
        val down = event.type == KeyEventType.KeyDown
        val sign = when (event.key) {
            if (upright) Key.DirectionUp else Key.DirectionRight -> 1
            if (upright) Key.DirectionDown else Key.DirectionLeft -> -1
            Key.DirectionUp -> return@onPreviewKeyEvent (!down || focus.moveFocus(FocusDirection.Up))
            Key.DirectionDown -> return@onPreviewKeyEvent (!down || focus.moveFocus(FocusDirection.Down))
            Key.DirectionLeft -> return@onPreviewKeyEvent (!down || focus.moveFocus(FocusDirection.Left))
            Key.DirectionRight -> return@onPreviewKeyEvent (!down || focus.moveFocus(FocusDirection.Right))
            else -> return@onPreviewKeyEvent false
        }
        if (down && step != null) {
            step(sign)
        } else if (down) {
            val unit = if (range.endInclusive - range.start <= 1f) 0.01f else 1f
            onChange((value + sign * unit * (1 + event.repeatCount / 4)).coerceIn(range))
        }
        true
    }
}

@Composable
fun EditorTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(), content = content)
