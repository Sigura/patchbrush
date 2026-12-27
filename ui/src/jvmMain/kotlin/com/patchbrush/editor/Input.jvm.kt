package com.patchbrush.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import java.awt.Point
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.image.BufferedImage

actual val isTelevision: Boolean = false

actual val KeyEvent.isFromRemote: Boolean get() = false

// The desktop has no pen history or trackpad gestures beyond what Compose already reports.
actual fun Modifier.watchPointerDevice(device: PointerDevice, canvas: CanvasState): Modifier = this

// Without a screen there is no cursor to hide, and AWT refuses to make one.
private val blankCursor by lazy {
    if (GraphicsEnvironment.isHeadless()) PointerIcon.Default
    else PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "none"))
}

actual val hiddenPointerIcon: PointerIcon
    @Composable get() = blankCursor

// AWT has no open hand: this is the pointing one.
actual val grabPointerIcon: PointerIcon
    @Composable get() = PointerIcon.Hand
