package com.patchbrush.editor

import android.graphics.RenderNode
import android.os.Build

actual fun maxBitmapSide(): Int {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 4096
    val node = RenderNode("size probe")
    val side = node.beginRecording().maximumBitmapWidth
    node.endRecording()
    return side
}

actual fun heapBytes(): Long = Runtime.getRuntime().maxMemory()

actual typealias PlatformUri = android.net.Uri

actual fun currentTimeMillis() = System.currentTimeMillis()

actual val androidx.compose.ui.input.key.KeyEvent.repeatCount: Int get() = nativeKeyEvent.repeatCount

actual fun logWarning(message: String, cause: Throwable?) {
    android.util.Log.w("Patchbrush", message, cause)
}

actual fun logInfo(message: String) {
    android.util.Log.i("Patchbrush", message)
}

actual fun elapsedMillis(): Long = android.os.SystemClock.elapsedRealtime()

actual val systemShowsCopies: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

actual val PlatformUri.fileName: String? get() = lastPathSegment
