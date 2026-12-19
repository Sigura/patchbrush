package com.patchbrush.editor

import core.inpaint.Inpainter
import kotlinx.coroutines.delay

/** Stands in for the real fill: waits a second and returns the input. */
class FakeInpainter : Inpainter {
    override suspend fun fill(rgba: ByteArray, w: Int, h: Int, hole: ByteArray, progress: (Float) -> Unit): ByteArray {
        for (step in 1..10) {
            delay(100)
            progress(step / 10f)
        }
        return rgba
    }
}
