package com.patchbrush.editor

import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import core.inpaint.neuralInput
import core.inpaint.neuralResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** MI-GAN or a model like it: takes what [neuralInput] makes, returns red, green and blue planes from -1 to 1. */
fun interface FillModel {
    /** @throws FillModelException when the model cannot run */
    fun run(input: FloatArray): FloatArray
}

class FillModelException(cause: Throwable) : Exception(cause.message, cause)

/** Fills with a model that `load` gives on the first fill. Each fill gets the region of [core.inpaint.neuralRegion]. */
class NeuralInpainter(load: () -> FillModel) : Inpainter {
    private val model by lazy(load)

    // One fill at a time: each one holds hundreds of megabytes while it runs.
    private val running = Mutex()

    override suspend fun fill(
        rgba: ByteArray,
        w: Int,
        h: Int,
        hole: ByteArray,
        opts: InpaintOptions,
        progress: (Float) -> Unit,
    ): ByteArray = withContext(Dispatchers.Default) {
        val input = neuralInput(rgba, w, h, hole) { !isActive }
        val output = running.withLock { model.run(input) }
        ensureActive()
        progress(1f)
        neuralResult(rgba, w, h, hole, output)
    }
}
