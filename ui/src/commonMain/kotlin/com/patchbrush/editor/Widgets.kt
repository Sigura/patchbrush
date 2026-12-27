package com.patchbrush.editor

import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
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
