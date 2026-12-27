package com.patchbrush.desktop

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import com.patchbrush.editor.FillModel
import com.patchbrush.editor.FillModelException
import core.inpaint.NEURAL_SIDE
import java.nio.FloatBuffer

/** MI-GAN from the resources, on the processor. */
class OnnxFillModel private constructor(private val session: OrtSession) : FillModel, AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val inputName = session.inputNames.single()

    override fun run(input: FloatArray): FloatArray = try {
        OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), longArrayOf(1, 4, NEURAL_SIDE.toLong(), NEURAL_SIDE.toLong())).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                val buffer = (result[0] as OnnxTensor).floatBuffer
                FloatArray(buffer.remaining()).also { buffer.get(it) }
            }
        }
    } catch (e: OrtException) {
        throw FillModelException(e)
    }

    override fun close() = session.close()

    companion object {
        /** @throws FillModelException when the model is missing or the runtime cannot load it */
        fun miGan(): OnnxFillModel {
            val bytes = OnnxFillModel::class.java.getResourceAsStream("/migan.onnx")?.use { it.readBytes() }
                ?: throw FillModelException(IllegalStateException("migan.onnx is not in the resources"))
            return try {
                OnnxFillModel(OrtEnvironment.getEnvironment().createSession(bytes, OrtSession.SessionOptions()))
            } catch (e: OrtException) {
                throw FillModelException(e)
            } catch (e: LinkageError) {
                // The native library is for another system, or a library it needs is missing.
                throw FillModelException(e)
            }
        }
    }
}
