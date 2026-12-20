package com.patchbrush.editor

import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import core.inpaint.inpaint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

class PatchMatchInpainter : Inpainter {
    override suspend fun fill(
        rgba: ByteArray,
        w: Int,
        h: Int,
        hole: ByteArray,
        opts: InpaintOptions,
        progress: (Float) -> Unit,
    ): ByteArray = withContext(Dispatchers.Default) {
        inpaint(rgba, w, h, hole, opts, progress) { !isActive }
    }
}
