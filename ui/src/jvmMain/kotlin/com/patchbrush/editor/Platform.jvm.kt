package com.patchbrush.editor

// Skia has no fixed limit to ask for. Tiles stay at most this many pixels on a side, and MAX_PIXELS in all.
actual fun maxBitmapSide(): Int = 8192

actual fun heapBytes(): Long = Runtime.getRuntime().maxMemory()
