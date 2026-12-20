package com.patchbrush.editor

import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.dp
import kotlin.math.pow

data class HeldKeys(val shift: Boolean = false, val alt: Boolean = false)

/** Receives what one finger, the pen or the left mouse button does, in canvas pixels. */
interface ToolInput {
    fun down(x: Float, y: Float, keys: HeldKeys = HeldKeys())
    fun move(x: Float, y: Float)
    fun up(x: Float, y: Float)

    /** The gesture turned into something else; nothing of it may stay. */
    fun cancel()

    /** The pointer stayed where it went down. True ends the gesture without an [up]. */
    fun longPress(x: Float, y: Float): Boolean = false

    /** A short tap with two or more fingers. */
    fun fingerTap(fingers: Int) = Unit
}

private enum class Mode { IDLE, TOOL, PINCH, MOUSE_PAN, IGNORED }

/**
 * Two fingers zoom and pan, the wheel scrolls, Ctrl + wheel zooms, the middle button and
 * Space + left button pan. Everything else goes to the tool. A second finger takes a running tool
 * gesture over as a pinch, and the rest of that gesture never reaches the tool again.
 */
fun Modifier.canvasGestures(
    canvas: CanvasState,
    tool: ToolInput,
    isSpaceHeld: () -> Boolean,
    doubleTapZooms: () -> Boolean,
): Modifier = pointerInput(canvas, tool) {
    val wheelStep = 64.dp.toPx()
    val taps = DoubleTap(viewConfiguration)
    var mode = Mode.IDLE
    var active: PointerInputChange? = null
    val gesture = GestureLog(viewConfiguration)

    fun setCursor(c: PointerInputChange, pressed: Boolean) {
        val touch = c.type == PointerType.Touch
        canvas.cursor = if (touch && !pressed) null else BrushCursor(c.position.x, c.position.y, touch)
    }

    fun start(event: PointerEvent) {
        val down = event.changes.firstOrNull { it.changedToDownIgnoreConsumed() }
        if (down == null) {
            if (event.type == PointerEventType.Exit) canvas.cursor = null else setCursor(event.changes.first(), pressed = false)
            return
        }
        val mouse = down.type == PointerType.Mouse
        mode = when {
            event.changes.count { it.pressed } > 1 -> Mode.PINCH
            mouse && (event.buttons.isTertiaryPressed || event.buttons.isPrimaryPressed && isSpaceHeld()) -> Mode.MOUSE_PAN
            mouse && !event.buttons.isPrimaryPressed -> Mode.IGNORED
            else -> Mode.TOOL
        }
        if (mode == Mode.TOOL) {
            active = down
            setCursor(down, pressed = true)
            tool.down(down.position.x, down.position.y, HeldKeys(event.keyboardModifiers.isShiftPressed, event.keyboardModifiers.isAltPressed))
        }
    }

    fun continueTool(event: PointerEvent) {
        val down = active
        val change = event.changes.firstOrNull { it.id == down?.id }
        if (down == null || change == null || event.changes.count { it.pressed } > 1) {
            tool.cancel()
            canvas.cursor = null
            mode = Mode.PINCH
            return
        }
        if (change.changedToUpIgnoreConsumed()) {
            mode = Mode.IDLE
            setCursor(change, pressed = false)
            // A consumed release is how Compose reports that the system cancelled the gesture.
            if (change.isConsumed) {
                tool.cancel()
                return
            }
            tool.up(change.position.x, change.position.y)
            if (taps.released(down, change) && doubleTapZooms()) canvas.toggleFit(change.position.x, change.position.y)
            return
        }
        if (change.positionChange() == Offset.Zero) return
        change.historical.forEach { tool.move(it.position.x, it.position.y) }
        tool.move(change.position.x, change.position.y)
        setCursor(change, pressed = true)
    }

    awaitPointerEventScope {
        try {
            while (true) {
                val event = if (mode == Mode.TOOL && gesture.mayBecomeLongPress) {
                    withTimeoutOrNull(gesture.untilLongPress) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent()
                }
                if (event == null) {
                    gesture.longPressSeen = true
                    val at = active?.position ?: continue
                    if (tool.longPress(at.x, at.y)) {
                        mode = Mode.IGNORED
                        canvas.cursor = null
                    }
                    continue
                }
                gesture.add(event)
                if (event.type == PointerEventType.Scroll) {
                    val change = event.changes.first()
                    val delta = change.scrollDelta
                    if (event.keyboardModifiers.isCtrlPressed) {
                        canvas.zoomBy(1.15f.pow(-delta.y), change.position.x, change.position.y)
                    } else {
                        canvas.panBy(-delta.x * wheelStep, -delta.y * wheelStep)
                    }
                    change.consume()
                    continue
                }
                when (mode) {
                    Mode.IDLE -> start(event)
                    Mode.TOOL -> continueTool(event)
                    Mode.PINCH -> {
                        val centroid = event.calculateCentroid(useCurrent = false)
                        if (centroid.isSpecified && event.changes.count { it.pressed } > 1) {
                            val pan = event.calculatePan()
                            canvas.zoomBy(event.calculateZoom(), centroid.x, centroid.y, pan.x, pan.y)
                        }
                    }
                    Mode.MOUSE_PAN -> event.changes.first().let {
                        canvas.panBy(it.positionChange().x, it.positionChange().y)
                        setCursor(it, pressed = true)
                    }
                    Mode.IGNORED -> Unit
                }
                if (mode != Mode.IDLE) {
                    if (mode != Mode.TOOL && event.changes.none { it.pressed }) {
                        if (mode == Mode.PINCH && gesture.isTap) tool.fingerTap(gesture.fingers)
                        mode = Mode.IDLE
                    }
                    event.changes.forEach { it.consume() }
                }
                canvas.touched = mode != Mode.IDLE
            }
        } finally {
            if (mode == Mode.TOOL) tool.cancel()
            canvas.touched = false
        }
    }
}

/** What the pointers have done since the first one went down. */
private class GestureLog(private val config: ViewConfiguration) {
    private val starts = mutableMapOf<PointerId, Offset>()
    private var startTime = 0L
    private var lastTime = 0L
    private var moved = false
    private var touch = false
    var fingers = 0
        private set
    var longPressSeen = false

    val mayBecomeLongPress get() = !moved && !longPressSeen
    val untilLongPress get() = (config.longPressTimeoutMillis - (lastTime - startTime)).coerceAtLeast(1)
    val isTap get() = touch && !moved && fingers > 1 && lastTime - startTime < config.longPressTimeoutMillis

    fun add(event: PointerEvent) {
        for (change in event.changes) {
            if (change.changedToDownIgnoreConsumed()) {
                if (event.changes.none { it.previousPressed }) {
                    starts.clear()
                    startTime = change.uptimeMillis
                    moved = false
                    longPressSeen = false
                    fingers = 0
                    touch = change.type == PointerType.Touch
                }
                starts[change.id] = change.position
            }
            val start = starts[change.id]
            if (start != null && (change.position - start).getDistance() > config.touchSlop) moved = true
            lastTime = change.uptimeMillis
        }
        fingers = maxOf(fingers, event.changes.count { it.pressed })
    }
}

private class DoubleTap(private val config: ViewConfiguration) {
    private var lastUpTime = Long.MIN_VALUE / 2
    private var lastPosition = Offset.Zero

    /** True when this release completes a double tap. */
    fun released(down: PointerInputChange, up: PointerInputChange): Boolean {
        val isTap = up.uptimeMillis - down.uptimeMillis < config.longPressTimeoutMillis &&
            (up.position - down.position).getDistance() < config.touchSlop
        val isSecond = isTap && down.uptimeMillis - lastUpTime < config.doubleTapTimeoutMillis &&
            (up.position - lastPosition).getDistance() < 8 * config.touchSlop
        lastUpTime = if (isTap && !isSecond) up.uptimeMillis else Long.MIN_VALUE / 2
        lastPosition = up.position
        return isSecond
    }
}
