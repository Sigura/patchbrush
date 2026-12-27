package com.patchbrush.editor

import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

data class HeldKeys(val shift: Boolean = false, val alt: Boolean = false, val ctrl: Boolean = false)

/**
 * Receives what one finger, the pen or the left mouse button does, in canvas pixels. Pressure runs
 * from 0 to 1 and is 1 for everything but a pen. `eraser` is the other end of the pen.
 */
interface ToolInput {
    fun down(x: Float, y: Float, keys: HeldKeys = HeldKeys(), pressure: Float = 1f, eraser: Boolean = false)
    fun move(x: Float, y: Float, pressure: Float = 1f)
    fun up(x: Float, y: Float)

    /** The gesture turned into something else; nothing of it may stay. */
    fun cancel()

    /** The pointer stayed where it went down. True ends the gesture without an [up]. */
    fun longPress(x: Float, y: Float): Boolean = false

    /** A short tap with two or more fingers. */
    fun fingerTap(fingers: Int) = Unit
}

private enum class Mode { IDLE, TOOL, PINCH, FINGER_PAN, MOUSE_PAN, IGNORED }

/** A hand that leaves the screen together with the pen can still touch it for a moment. */
private const val IGNORED_AFTER_PEN_MS = 300

/**
 * Two fingers zoom and pan, the wheel zooms at the pointer, a trackpad swipe and Alt + wheel scroll, Shift + wheel scrolls sideways,
 * the middle button and Space + left button pan, the right button opens the menu. Everything else
 * goes to the tool. A second finger takes a running tool gesture over as a pinch, and the rest of
 * that gesture never reaches the tool again. A pen comes before fingers, which may be a resting palm:
 * they neither disturb its stroke nor keep it from starting one, and right after it they do nothing.
 * With `penOnly`, fingers only move and zoom the image once a pen was seen.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.canvasGestures(
    canvas: CanvasState,
    tool: ToolInput,
    isSpaceHeld: () -> Boolean,
    doubleTapZooms: () -> Boolean,
    penOnly: () -> Boolean,
    onMenu: (Offset) -> Unit,
): Modifier {
    val device = remember { PointerDevice() }
    return watchPointerDevice(device, canvas).canvasPointerInput(canvas, tool, device, isSpaceHeld, doubleTapZooms, penOnly, onMenu)
}

/** A pointer icon that shows nothing, for when the brush outline stands for the pointer. */
expect val hiddenPointerIcon: PointerIcon
    @Composable get

/** The pointer while it moves the image: a hand, where the platform has one. */
expect val grabPointerIcon: PointerIcon
    @Composable get

/** Keeps `device` up to date with what the platform says about the pointer, and passes pen events to the front buffer. */
expect fun Modifier.watchPointerDevice(device: PointerDevice, canvas: CanvasState): Modifier

private fun Modifier.canvasPointerInput(
    canvas: CanvasState,
    tool: ToolInput,
    device: PointerDevice,
    isSpaceHeld: () -> Boolean,
    doubleTapZooms: () -> Boolean,
    penOnly: () -> Boolean,
    onMenu: (Offset) -> Unit,
): Modifier = pointerInput(canvas, tool) {
    val wheelStep = 64.dp.toPx()
    val zoomLimit = ZoomLimit()
    val taps = DoubleTap(viewConfiguration)
    var mode = Mode.IDLE
    var active: PointerInputChange? = null
    val gesture = GestureLog(viewConfiguration)
    var penUpTime = Long.MIN_VALUE / 2

    fun setCursor(c: PointerInputChange, pressed: Boolean) {
        val touch = device.isTouch(c)
        // Moving the outline would draw the window again, which the layer is there to avoid.
        val isOnLayer = pressed && device.isPen(c) && canvas.layer?.isDrawing == true
        canvas.cursor = if (touch && !pressed || isOnLayer) null else BrushCursor(c.position.x, c.position.y, touch)
    }

    fun start(event: PointerEvent) {
        val down = device.penDown(event) ?: event.changes.firstOrNull { it.changedToDownIgnoreConsumed() }
        if (down == null) {
            if (event.type == PointerEventType.Exit) canvas.cursor = null else setCursor(event.changes.first(), pressed = false)
            return
        }
        val mouse = device.isMouse(down)
        mode = when {
            device.isPen(down) -> Mode.TOOL
            device.isTouch(down) && down.uptimeMillis - penUpTime < IGNORED_AFTER_PEN_MS -> Mode.IGNORED
            device.isSwipe -> Mode.MOUSE_PAN
            device.isPinch || event.changes.count { it.pressed } > 1 -> Mode.PINCH
            mouse && (event.buttons.isTertiaryPressed || event.buttons.isPrimaryPressed && isSpaceHeld()) -> Mode.MOUSE_PAN
            mouse && !event.buttons.isPrimaryPressed -> Mode.IGNORED
            device.isTouch(down) && penOnly() && canvas.penSeen -> Mode.FINGER_PAN
            else -> Mode.TOOL
        }
        if (mode == Mode.IGNORED && event.buttons.isSecondaryPressed) onMenu(down.position)
        active = down
        if (mode == Mode.TOOL) {
            val keys = event.keyboardModifiers
            canvas.penDown = device.isPen(down)
            tool.down(
                down.position.x, down.position.y, HeldKeys(keys.isShiftPressed, keys.isAltPressed, keys.isCtrlPressed || device.isPen(down) && device.penButton),
                device.pressure(down), eraser = down.type == PointerType.Eraser,
            )
            setCursor(down, pressed = true)
        }
    }

    fun continueTool(event: PointerEvent) {
        val down = active
        val change = event.changes.firstOrNull { it.id == down?.id }
        if (down == null || change == null || !device.isPen(down) && event.changes.count { it.pressed } > 1) {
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
        change.historical.forEach { tool.move(it.position.x, it.position.y, device.pressure(change, it.uptimeMillis)) }
        tool.move(change.position.x, change.position.y, device.pressure(change))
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
                gesture.add(event, device)
                if (event.changes.any { device.isMouse(it) }) canvas.mouseSeen = true
                for (change in event.changes) {
                    if (!device.isPen(change)) continue
                    canvas.penSeen = true
                    if (change.changedToUpIgnoreConsumed()) penUpTime = change.uptimeMillis
                }
                if (event.type == PointerEventType.Scroll) {
                    val change = event.changes.first()
                    val delta = change.scrollDelta
                    val keys = event.keyboardModifiers
                    when {
                        keys.isShiftPressed -> canvas.panBy(-(delta.x + delta.y) * wheelStep, 0f)
                        keys.isAltPressed || !keys.isCtrlPressed && !isWheelNotch(delta) -> canvas.panBy(-delta.x * wheelStep, -delta.y * wheelStep)
                        else -> {
                            val levels = zoomLimit.allowed(-delta.y, change.uptimeMillis)
                            canvas.zoomBy(ZOOM_STEP.pow(levels), change.position.x, change.position.y)
                        }
                    }
                    change.consume()
                    continue
                }
                if (mode != Mode.IDLE && device.penDown(event) != null) {
                    if (mode == Mode.TOOL) tool.cancel()
                    mode = Mode.IDLE
                }
                when (mode) {
                    Mode.IDLE -> start(event)
                    Mode.TOOL -> continueTool(event)
                    Mode.PINCH, Mode.FINGER_PAN -> {
                        val centroid = event.calculateCentroid(useCurrent = false)
                        // A single finger has to move a little first: it can be a palm that arrives before the pen.
                        val isMoving = event.changes.count { it.pressed } > 1 || mode == Mode.FINGER_PAN && gesture.moved
                        if (centroid.isSpecified && isMoving) {
                            val pan = event.calculatePan()
                            canvas.zoomBy(event.calculateZoom(), centroid.x, centroid.y, pan.x, pan.y)
                        }
                    }
                    Mode.MOUSE_PAN -> event.changes.first().let {
                        canvas.panBy(it.positionChange().x, it.positionChange().y)
                        // A swipe moves an invisible finger; the pointer on the screen stays where it is.
                        if (!device.isSwipe) setCursor(it, pressed = true)
                    }
                    Mode.IGNORED -> Unit
                }
                if (mode != Mode.IDLE) {
                    if (mode != Mode.TOOL && event.changes.none { it.pressed }) {
                        if ((mode == Mode.PINCH || mode == Mode.FINGER_PAN) && gesture.isTap) tool.fingerTap(gesture.fingers)
                        val down = active
                        val up = event.changes.firstOrNull { it.id == down?.id }
                        if (mode == Mode.FINGER_PAN && gesture.fingers == 1 && down != null && up != null && taps.released(down, up)) {
                            canvas.toggleFit(up.position.x, up.position.y)
                        }
                        mode = Mode.IDLE
                    }
                    event.changes.forEach { it.consume() }
                }
                canvas.touched = mode != Mode.IDLE
                canvas.panning = mode == Mode.MOUSE_PAN
                canvas.drawing = mode == Mode.TOOL && gesture.moved
            }
        } finally {
            if (mode == Mode.TOOL) tool.cancel()
            canvas.touched = false
            canvas.panning = false
            canvas.drawing = false
        }
    }
}

/**
 * What Compose does not tell about a pointer. From Android 14 on a trackpad is a mouse whose pointer
 * has the type of a finger, and its gestures arrive as invisible fingers: one for a swipe, two for a pinch.
 */
class PointerDevice {
    var mouseSource = false
        internal set
    var isSwipe = false
        internal set
    var isPinch = false
        internal set

    /** The side button of the pen is held. */
    var penButton = false
        internal set

    /** Pressure of the pen by event time. Compose passes on only the positions of the history. */
    internal val penHistory = HashMap<Long, Float>()

    /** A pen can have the source of a mouse too, but it stays a pen. */
    fun isMouse(change: PointerInputChange) = change.type == PointerType.Mouse || change.type == PointerType.Touch && mouseSource

    fun isTouch(change: PointerInputChange) = change.type == PointerType.Touch && !mouseSource

    fun isPen(change: PointerInputChange) = change.type == PointerType.Stylus || change.type == PointerType.Eraser

    fun penDown(event: PointerEvent) = event.changes.firstOrNull { isPen(it) && it.changedToDownIgnoreConsumed() }

    fun pressure(change: PointerInputChange, time: Long = change.uptimeMillis): Float =
        if (isPen(change)) (penHistory[time] ?: change.pressure).coerceIn(0f, 1f) else 1f
}

/**
 * A mouse wheel moves in whole steps and only up and down. A trackpad swipe also arrives as scrolling,
 * in fractions of a step or sideways, and moves the image instead of zooming it.
 */
private fun isWheelNotch(delta: Offset) = delta.x == 0f && delta.y != 0f && abs(delta.y - delta.y.roundToInt()) < 0.001f

private const val ZOOM_LEVELS_PER_SECOND = 10

/** Lets one wheel step through at once and [ZOOM_LEVELS_PER_SECOND] in a row, so a trackpad fling does not jump. */
private class ZoomLimit {
    private var available = 1f
    private var lastTime = 0L

    fun allowed(levels: Float, time: Long): Float {
        available = (available + (time - lastTime) * ZOOM_LEVELS_PER_SECOND / 1000f).coerceIn(0f, 1f)
        lastTime = time
        return levels.coerceIn(-available, available).also { available -= abs(it) }
    }
}

/** What the pointers have done since the first one went down. */
private class GestureLog(private val config: ViewConfiguration) {
    private val starts = mutableMapOf<PointerId, Offset>()
    private var startTime = 0L
    private var lastTime = 0L
    var moved = false
        private set
    private var touch = false
    var fingers = 0
        private set
    var longPressSeen = false

    val mayBecomeLongPress get() = !moved && !longPressSeen
    val untilLongPress get() = (config.longPressTimeoutMillis - (lastTime - startTime)).coerceAtLeast(1)
    val isTap get() = touch && !moved && fingers > 1 && lastTime - startTime < config.longPressTimeoutMillis

    fun add(event: PointerEvent, device: PointerDevice) {
        for (change in event.changes) {
            if (change.changedToDownIgnoreConsumed()) {
                if (device.isPen(change) || event.changes.none { it.previousPressed }) {
                    starts.clear()
                    startTime = change.uptimeMillis
                    moved = false
                    longPressSeen = false
                    fingers = 0
                    touch = device.isTouch(change)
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
