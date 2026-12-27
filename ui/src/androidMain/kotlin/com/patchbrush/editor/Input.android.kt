package com.patchbrush.editor

import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon as AndroidPointerIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.platform.LocalContext

actual val isTelevision: Boolean
    get() = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION

// Keys of a remote that come through HDMI have no device of their own.
actual val KeyEvent.isFromRemote: Boolean
    get() {
        val device = nativeKeyEvent.device
        return device?.keyboardType == InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC || isTelevision && (device == null || device.isVirtual)
    }

// Compose calls the spy with every MotionEvent before the pointer input sees it.
@OptIn(ExperimentalComposeUiApi::class)
actual fun Modifier.watchPointerDevice(device: PointerDevice, canvas: CanvasState): Modifier = motionEventSpy {
    device.update(it)
    (canvas.layer as? MotionRecorder)?.record(it)
}

/** A [PenLayer] that takes every event of a pen on the canvas. */
interface MotionRecorder {
    fun record(event: MotionEvent)
}

fun MotionEvent.penIndex(): Int? =
    (0 until pointerCount).firstOrNull { getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS || getToolType(it) == MotionEvent.TOOL_TYPE_ERASER }

private fun PointerDevice.update(event: MotionEvent) {
    penHistory.clear()
    val pen = event.penIndex()
    if (pen != null) for (h in 0 until event.historySize) penHistory[event.getHistoricalEventTime(h)] = event.getHistoricalPressure(pen, h)
    penButton = event.isButtonPressed(MotionEvent.BUTTON_STYLUS_PRIMARY)
    mouseSource = event.isFromSource(InputDevice.SOURCE_MOUSE)
    val gesture = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) event.classification else MotionEvent.CLASSIFICATION_NONE
    isSwipe = gesture == MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE
    isPinch = gesture == MotionEvent.CLASSIFICATION_PINCH
}

actual val hiddenPointerIcon: PointerIcon
    @Composable get() {
        val context = LocalContext.current
        return remember(context) { PointerIcon(AndroidPointerIcon.getSystemIcon(context, AndroidPointerIcon.TYPE_NULL)) }
    }

actual val grabPointerIcon: PointerIcon
    @Composable get() {
        val context = LocalContext.current
        return remember(context) { PointerIcon(AndroidPointerIcon.getSystemIcon(context, AndroidPointerIcon.TYPE_GRAB)) }
    }
