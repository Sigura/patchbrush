package com.patchbrush.taptest

import android.graphics.Bitmap
import com.patchbrush.editor.ImageSurface
import com.patchbrush.editor.ToolSettings
import com.patchbrush.editor.colorSpace
import com.patchbrush.migan.ImageModel
import com.patchbrush.neuraltest.extraMegabytes
import com.patchbrush.neuraltest.median
import core.IntRect
import core.Point
import core.document.EditDocument
import core.document.layerPixels
import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import core.inpaint.maskRegion
import core.mask.MaskOp
import core.mask.combineMasks
import core.mask.selectObject
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.max

private const val PICTURE_SIDE = 1600
private const val SAMPLE_SIDE = 1500
private const val REPEATS = 10

/** Adds the object at `tap`, in document pixels, to `mask`. */
fun addObject(document: EditDocument<ImageSurface>, mask: ByteArray?, tap: Point, model: ImageModel): ByteArray {
    val w = document.width
    val h = document.height
    val grow = max(2, max(w, h) / 1000)
    val found = selectObject(w, h, tap, grow, { layerPixels(document.active, it) }, model::run)
    return combineMasks(mask, found, MaskOp.ADD)
}

/** What Smart Patch makes of the selected pixels, with their surroundings. Returns null when nothing is selected. */
suspend fun fillSelected(document: EditDocument<ImageSurface>, mask: ByteArray, settings: ToolSettings, texture: Inpainter): Bitmap? {
    val region = maskRegion(mask, document.width, document.height, settings.searchArea.marginFactor) ?: return null
    val area = region.area
    val filled = texture.fill(layerPixels(document.active, area), area.w, area.h, region.hole, InpaintOptions(settings.patchRadius))
    val whole = Bitmap.createBitmap(area.w, area.h, Bitmap.Config.ARGB_8888, true, document.original.colorSpace)
    whole.copyPixelsFromBuffer(ByteBuffer.wrap(filled))
    val scale = (PICTURE_SIDE.toFloat() / max(area.w, area.h)).coerceAtMost(1f)
    return Bitmap.createScaledBitmap(whole, max(1, (area.w * scale).toInt()), max(1, (area.h * scale).toInt()), true)
}

/** `mask` is what the model selects on a synthetic image. */
class TapReport(val firstSeconds: Double, val medianSeconds: Double, val extraMegabytes: Int, val mask: ByteArray) {
    override fun toString() = String.format(
        Locale.ROOT, "first tap with loading %.2f s, median of %d more %.3f s, extra memory %d MB",
        firstSeconds, REPEATS, medianSeconds, extraMegabytes,
    )
}

/** Loads the model with `load` and times taps on a disc in a synthetic image. */
suspend fun measureTaps(load: () -> ImageModel): TapReport {
    val side = SAMPLE_SIDE
    val tap = Point(side / 2.0, side / 2.0)
    val read = { area: IntRect ->
        ByteArray(area.w * area.h * 4) { i ->
            val dx = area.x + i / 4 % area.w - side / 2
            val dy = area.y + i / 4 / area.w - side / 2
            val inside = dx * dx + dy * dy < side * side / 25
            (if (i % 4 == 3) 255 else if (inside) intArrayOf(200, 60, 40)[i % 4] else 150 + dy / 12).toByte()
        }
    }
    var mask = ByteArray(0)
    val times = mutableListOf<Double>()
    val memory = extraMegabytes { sample ->
        var start = System.nanoTime()
        load().use { model ->
            repeat(REPEATS + 1) {
                mask = selectObject(side, side, tap, 0, read, model::run)
                times += (System.nanoTime() - start) / 1e9
                start = System.nanoTime()
            }
            sample()
        }
    }
    return TapReport(times[0], median(times.drop(1)), memory, mask)
}
