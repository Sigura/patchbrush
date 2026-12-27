package com.patchbrush.editor

// Skia has no fixed limit to ask for. Tiles stay at most this many pixels on a side, and MAX_PIXELS in all.
actual fun maxBitmapSide(): Int = 8192

actual fun heapBytes(): Long = Runtime.getRuntime().maxMemory()

actual abstract class PlatformUri {
    actual abstract override fun toString(): String
}

/** A file on the computer, by its absolute path. */
data class DesktopFile(val path: String) : PlatformUri() {
    override fun toString() = path
}

actual fun currentTimeMillis() = System.currentTimeMillis()

// AWT sends a held key again and again without counting.
actual val androidx.compose.ui.input.key.KeyEvent.repeatCount: Int get() = 0
