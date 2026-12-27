package com.patchbrush.desktop

import com.patchbrush.editor.NeuralInpainter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OnnxFillModelTest {
    @Test
    fun miGanFillsAHoleInAGradientAndKeepsTheRest() = runBlocking {
        val w = 600
        val h = 400
        fun truth(x: Int, y: Int, c: Int) = when (c) { 0 -> x * 255 / w; 1 -> y * 255 / h; 2 -> 128; else -> 255 }
        val rgba = ByteArray(w * h * 4) { truth(it / 4 % w, it / 4 / w, it % 4).toByte() }
        val hole = ByteArray(w * h) { if (it % w in 450 until 550 && it / w in 50 until 150) 1 else 0 }

        val filled = NeuralInpainter(OnnxFillModel::miGan).fill(rgba, w, h, hole)

        var model = 0.0
        var gray = 0.0
        for (p in 0 until w * h) for (c in 0..3) {
            val got = filled[p * 4 + c].toInt() and 255
            if (hole[p].toInt() == 0) {
                assertEquals("pixel ${p % w}, ${p / w} outside the hole", rgba[p * 4 + c], filled[p * 4 + c])
            } else if (c < 3) {
                model += abs(got - truth(p % w, p / w, c))
                gray += abs(128 - truth(p % w, p / w, c))
            }
        }
        // Grey knows nothing of the surroundings, which are far from grey here.
        assertTrue("model error $model, grey error $gray", model < gray)
    }
}
