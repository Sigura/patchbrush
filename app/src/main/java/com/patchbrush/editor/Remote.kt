package com.patchbrush.editor

import android.content.res.Configuration
import android.content.res.Resources
import android.view.InputDevice
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import kotlin.math.min

internal val isTelevision: Boolean
    get() = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION

/**
 * A remote has no Tab key: its arrows are the only way off the canvas. Keys of a remote that come
 * through HDMI have no device of their own.
 */
internal val KeyEvent.isFromRemote: Boolean
    get() {
        val device = nativeKeyEvent.device
        return device?.keyboardType == InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC || isTelevision && (device == null || device.isVirtual)
    }

private val KeyEvent.isOk: Boolean
    get() = key == Key.DirectionCenter || (key == Key.Enter || key == Key.NumPadEnter) && isFromRemote

/** How far one key press moves the pointer, and how far it goes at most when the key is held, in dp. */
private const val FIRST_STEP = 2
private const val LONGEST_STEP = 24

/**
 * Stands in for a finger. OK on the canvas turns the pointer on, the arrows move it, OK puts it
 * down and lifts it again. With the Pan tool the arrows move the image.
 */
class RemoteKeys(private val canvas: CanvasState, private val input: ToolInput) {
    private var okDown = false
    private var okHeld = false

    /** `oneTap` is true when the tool has nothing to drag. */
    fun onKey(event: KeyEvent, tool: Tool, oneTap: Boolean, busy: Boolean, onMenu: (Offset) -> Unit): Boolean {
        if (canvas.image == null) return false
        if (event.isOk) {
            if (event.type == KeyEventType.KeyDown) {
                okHeld = okDown && event.nativeKeyEvent.repeatCount > 0
                okDown = true
            } else if (okDown) {
                // The menu opens on the release: one that is open before it would take the release as a click.
                okDown = false
                ok(tool, oneTap, busy, onMenu)
            }
            return true
        }
        if (canvas.pointer == null || event.type != KeyEventType.KeyDown) return false
        val step = min(FIRST_STEP + event.nativeKeyEvent.repeatCount, LONGEST_STEP) * canvas.density
        val by = when (event.key) {
            Key.DirectionLeft -> Offset(-step, 0f)
            Key.DirectionRight -> Offset(step, 0f)
            Key.DirectionUp -> Offset(0f, -step)
            Key.DirectionDown -> Offset(0f, step)
            else -> return false
        }
        if (tool == Tool.PAN) {
            canvas.panBy(-by.x, -by.y)
        } else {
            canvas.movePointer(by)
            if (canvas.pointerDown) canvas.pointer?.let { input.move(it.x, it.y) }
        }
        return true
    }

    private fun ok(tool: Tool, oneTap: Boolean, busy: Boolean, onMenu: (Offset) -> Unit) {
        val at = canvas.pointer
        when {
            canvas.pointerDown -> lift()
            at == null -> canvas.showPointer()
            okHeld -> onMenu(at)
            tool == Tool.PAN -> canvas.toggleFit(at.x, at.y)
            !busy -> {
                input.down(at.x, at.y)
                canvas.pointerDown = true
                canvas.touched = true
                if (oneTap) lift()
            }
        }
    }

    private fun lift() {
        val at = canvas.pointer
        if (canvas.pointerDown && at != null) input.up(at.x, at.y)
        canvas.releasePointer()
    }

    /** Ends what the pointer does and hides it. */
    fun leave() {
        lift()
        okDown = false
        canvas.pointer = null
    }
}

/**
 * The arrows along a slider change it; the other two go on to the next control, which Material 1.4
 * no longer does, as it takes all four arrows. One press is 1%, or one unit of a longer range, and
 * a held key speeds up. `step`, when given, takes a press instead, with +1 or -1.
 */
internal fun Modifier.sliderKeys(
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
            onChange((value + sign * unit * (1 + event.nativeKeyEvent.repeatCount / 4)).coerceIn(range))
        }
        true
    }
}
