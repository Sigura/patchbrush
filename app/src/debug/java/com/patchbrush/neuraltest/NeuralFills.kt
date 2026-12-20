package com.patchbrush.neuraltest

import android.graphics.Bitmap
import android.os.Debug
import com.patchbrush.editor.ImageSurface
import com.patchbrush.editor.ToolSettings
import com.patchbrush.editor.colorSpace
import com.patchbrush.migan.ImageModel
import core.IntRect
import core.document.EditDocument
import core.document.layerPixels
import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import core.inpaint.NEURAL_SIDE
import core.inpaint.Stroke
import core.inpaint.maskRegion
import core.inpaint.neuralInput
import core.inpaint.neuralRegion
import core.inpaint.neuralResult
import core.intersect
import core.mask.maskBounds
import core.mask.strokeMask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

private const val PICTURE_SIDE = 1600
private const val REPEATS = 10
private const val SAMPLE_MS = 50L

enum class Engine(val label: String) { TEXTURE("Smart Patch"), NEURAL("MI-GAN") }

class EngineFill(val engine: Engine, val picture: Bitmap, val seconds: Double)

/** The same hole filled by both engines, in the order in which they are shown. */
class Comparison(val hole: IntRect, val fills: List<EngineFill>)

fun modelFill(model: ImageModel, rgba: ByteArray, w: Int, h: Int, hole: ByteArray): ByteArray =
    neuralResult(rgba, w, h, hole, model.run(neuralInput(rgba, w, h, hole)))

/** `strokes` are in document pixels. Returns null when they miss the image. */
suspend fun compareEngines(
    document: EditDocument<ImageSurface>,
    strokes: List<Stroke>,
    settings: ToolSettings,
    texture: Inpainter,
    model: ImageModel,
    modelFirst: Boolean,
): Comparison? {
    val w = document.width
    val h = document.height
    val mask = ByteArray(w * h)
    for (stroke in strokes) {
        val one = strokeMask(stroke.points, stroke.diameter, w, h)
        for (i in mask.indices) if (one[i].toInt() != 0) mask[i] = 1
    }
    val shown = neuralRegion(mask, w, h) ?: return null
    val region = maskRegion(mask, w, h, settings.searchArea.marginFactor) ?: return null
    val space = document.original.colorSpace

    var start = System.nanoTime()
    val pixels = layerPixels(document.active, shown.area)
    val neural = modelFill(model, pixels, shown.area.w, shown.area.h, shown.hole)
    val neuralSeconds = (System.nanoTime() - start) / 1e9

    start = System.nanoTime()
    val source = layerPixels(document.active, region.area)
    val filled = texture.fill(source, region.area.w, region.area.h, region.hole, InpaintOptions(settings.patchRadius))
    val textureSeconds = (System.nanoTime() - start) / 1e9
    val common = checkNotNull(intersect(region.area, shown.area))
    for (y in common.y until common.y + common.h) {
        val from = ((y - region.area.y) * region.area.w + common.x - region.area.x) * 4
        filled.copyInto(pixels, ((y - shown.area.y) * shown.area.w + common.x - shown.area.x) * 4, from, from + common.w * 4)
    }

    fun picture(rgba: ByteArray): Bitmap {
        val whole = Bitmap.createBitmap(shown.area.w, shown.area.h, Bitmap.Config.ARGB_8888, true, space)
        whole.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
        val scale = (PICTURE_SIDE.toFloat() / max(whole.width, whole.height)).coerceAtMost(1f)
        return Bitmap.createScaledBitmap(whole, (whole.width * scale).toInt(), (whole.height * scale).toInt(), true)
    }

    val fills = listOf(
        EngineFill(Engine.NEURAL, picture(neural), neuralSeconds),
        EngineFill(Engine.TEXTURE, picture(pixels), textureSeconds),
    )
    val hole = checkNotNull(maskBounds(mask, w, h))
    return Comparison(hole, if (modelFirst) fills else fills.reversed())
}

/** `error` is how far the fill of a smooth gradient is off on average, from 0 to 255. */
class ModelReport(
    val fullyOnGpu: Boolean, val firstSeconds: Double, val medianSeconds: Double,
    val extraMegabytes: Int, val error: Double,
) {
    override fun toString() = String.format(
        Locale.ROOT,
        "Whole model on the GPU: %s\nFirst fill with loading: %.2f s\nMedian of %d more: %.3f s\nExtra memory at the peak: %d MB\nError on a smooth gradient: %.1f of 255",
        if (fullyOnGpu) "yes" else "no", firstSeconds, REPEATS, medianSeconds, extraMegabytes, error,
    )
}

/** Loads the model with `load` and times fills of a synthetic image. */
suspend fun measureModel(load: () -> ImageModel, usedMemoryKb: () -> Int = ::usedMemoryKb): ModelReport {
    val side = NEURAL_SIDE
    val photo = ByteArray(side * side * 4) { i ->
        when (i % 4) {
            0 -> (i / 4 % side / 4 + 60).toByte()
            1 -> (i / 4 / side / 4 + 60).toByte()
            2 -> 120
            else -> 255.toByte()
        }
    }
    val hole = ByteArray(side * side) { if (it % side in 200 until 300 && it / side in 200 until 300) 1 else 0 }
    val blanked = photo.copyOf()
    for (i in hole.indices) if (hole[i].toInt() != 0) blanked.fill(0, i * 4, i * 4 + 3)

    val times = mutableListOf<Double>()
    var filled = photo
    fun timed(block: () -> Unit) {
        val start = System.nanoTime()
        block()
        times += (System.nanoTime() - start) / 1e9
    }
    var fullyOnGpu = false
    val extraMegabytes = extraMegabytes(usedMemoryKb) { sample ->
        val start = System.nanoTime()
        load().use { model ->
            filled = modelFill(model, blanked, side, side, hole)
            times += (System.nanoTime() - start) / 1e9
            repeat(REPEATS) { timed { filled = modelFill(model, blanked, side, side, hole) } }
            sample()
            fullyOnGpu = model.isFullyOnGpu
        }
    }
    var off = 0L
    for (i in hole.indices) if (hole[i].toInt() != 0) for (c in 0..2) {
        off += abs((filled[i * 4 + c].toInt() and 255) - (photo[i * 4 + c].toInt() and 255))
    }
    return ModelReport(fullyOnGpu, times[0], median(times.drop(1)), extraMegabytes, off / (3.0 * hole.count { it.toInt() != 0 }))
}

fun median(values: List<Double>): Double = values.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

/** How far the memory of the app rises while `block` runs. `block` calls its argument when the use is at its highest. */
suspend fun extraMegabytes(usedMemoryKb: () -> Int = ::usedMemoryKb, block: (sample: () -> Unit) -> Unit): Int = coroutineScope {
    Runtime.getRuntime().gc()
    val before = usedMemoryKb()
    var peak = before
    val sampler = launch(Dispatchers.IO) {
        while (true) {
            peak = max(peak, usedMemoryKb())
            delay(SAMPLE_MS)
        }
    }
    try {
        block { peak = max(peak, usedMemoryKb()) }
    } finally {
        sampler.cancelAndJoin()
    }
    (peak - before) / 1024
}

/** Memory of the app including graphics memory, where the GPU keeps the model. */
private fun usedMemoryKb(): Int = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss
