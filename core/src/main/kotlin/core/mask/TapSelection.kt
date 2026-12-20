package core.mask

import core.IntRect
import core.Point
import core.inpaint.scaleWeights
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Width and height of the image MagicTouch works on. */
const val TAP_SIDE = 512

private const val STRIP = 256
private const val CLOSE_UP = 1.5

/**
 * Mask of the object at `tap` in a w×h image. The model first sees the whole image and then a close-up of
 * what it found, because its mask of a whole photo is coarse. The mask grows by `grow` pixels to cover the
 * edges of the object. `read` returns the RGBA of an area.
 */
fun selectObject(
    w: Int, h: Int, tap: Point, grow: Int,
    read: (IntRect) -> ByteArray,
    model: (FloatArray) -> FloatArray,
    isCancelled: () -> Boolean = { false },
): ByteArray {
    fun look(area: IntRect) = tapMask(model(tapInput(area, tap, read, isCancelled)), area, w, h)
    val rough = look(IntRect(0, 0, w, h))
    val found = maskBounds(rough, w, h) ?: return rough
    val near = closeUp(found, tap, w, h)
    val fine = if (near == null) null else look(near).takeIf { maskBounds(it, w, h) != null }
    return growMask(fine ?: rough, w, h, grow)
}

/** The area around the object and the tap for a second look, or null when that would show little more detail. */
internal fun closeUp(found: IntRect, tap: Point, w: Int, h: Int): IntRect? {
    val tapX = tap.x.toInt().coerceIn(0, w - 1)
    val tapY = tap.y.toInt().coerceIn(0, h - 1)
    val x0 = min(found.x, tapX)
    val y0 = min(found.y, tapY)
    val x1 = max(found.x + found.w, tapX + 1)
    val y1 = max(found.y + found.h, tapY + 1)
    val side = max(TAP_SIDE, (max(x1 - x0, y1 - y0) * CLOSE_UP).roundToInt())
    val areaW = min(side, w)
    val areaH = min(side, h)
    if (max(areaW, areaH) > max(w, h) / CLOSE_UP) return null
    return IntRect(((x0 + x1 - areaW) / 2).coerceIn(0, w - areaW), ((y0 + y1 - areaH) / 2).coerceIn(0, h - areaH), areaW, areaH)
}

/** The input of MagicTouch: red, green, blue and the tap for each pixel of the area, stretched to a square. */
internal fun tapInput(area: IntRect, tap: Point, read: (IntRect) -> ByteArray, isCancelled: () -> Boolean = { false }): FloatArray {
    val across = scaleWeights(area.w, TAP_SIDE)
    val down = scaleWeights(area.h, TAP_SIDE)
    val out = FloatArray(4 * TAP_SIDE * TAP_SIDE)
    val row = FloatArray(3 * TAP_SIDE)
    for (top in 0 until area.h step STRIP) {
        if (isCancelled()) throw CancellationException("cancelled")
        val rows = min(STRIP, area.h - top)
        val rgba = read(IntRect(area.x, area.y + top, area.w, rows))
        for (y in 0 until rows) {
            for (tx in 0 until TAP_SIDE) for (c in 0..2) {
                var sum = 0f
                val part = across[tx]
                for (k in part.values.indices) sum += (rgba[(y * area.w + part.start + k) * 4 + c].toInt() and 255) * part.values[k]
                row[tx * 3 + c] = sum / 255
            }
            for (ty in 0 until TAP_SIDE) {
                val weight = down[ty].values.getOrNull(top + y - down[ty].start) ?: continue
                for (tx in 0 until TAP_SIDE) for (c in 0..2) out[(ty * TAP_SIDE + tx) * 4 + c] += row[tx * 3 + c] * weight
            }
        }
    }
    val x = ((tap.x - area.x) * TAP_SIDE / area.w).toInt().coerceIn(0, TAP_SIDE - 1)
    val y = ((tap.y - area.y) * TAP_SIDE / area.h).toInt().coerceIn(0, TAP_SIDE - 1)
    // MediaPipe marks a tap with a filled circle of radius 1, which is a plus of five pixels.
    for (dy in -1..1) for (dx in -1..1) {
        if (abs(dx) + abs(dy) > 1 || x + dx !in 0 until TAP_SIDE || y + dy !in 0 until TAP_SIDE) continue
        out[((y + dy) * TAP_SIDE + x + dx) * 4 + 3] = 1f
    }
    return out
}

/** The mask of a w×h image from what the model returned for `area`: how sure it is of each pixel, from 0 to 1. */
internal fun tapMask(output: FloatArray, area: IntRect, w: Int, h: Int): ByteArray {
    val mask = ByteArray(w * h)
    for (y in 0 until area.h) {
        val fy = ((y + 0.5f) * TAP_SIDE / area.h - 0.5f).coerceIn(0f, TAP_SIDE - 1f)
        val y0 = fy.toInt()
        val y1 = min(y0 + 1, TAP_SIDE - 1)
        for (x in 0 until area.w) {
            val fx = ((x + 0.5f) * TAP_SIDE / area.w - 0.5f).coerceIn(0f, TAP_SIDE - 1f)
            val x0 = fx.toInt()
            val x1 = min(x0 + 1, TAP_SIDE - 1)
            val upper = output[y0 * TAP_SIDE + x0] * (1 - fx + x0) + output[y0 * TAP_SIDE + x1] * (fx - x0)
            val lower = output[y1 * TAP_SIDE + x0] * (1 - fx + x0) + output[y1 * TAP_SIDE + x1] * (fx - x0)
            if (upper + (lower - upper) * (fy - y0) > 0.5f) mask[(area.y + y) * w + area.x + x] = 1
        }
    }
    return mask
}

/** Adds the pixels that are at most `by` columns and `by` rows away from a selected one. */
fun growMask(mask: ByteArray, w: Int, h: Int, by: Int): ByteArray {
    fun spread(from: ByteArray, lines: Int, nextLine: Int, length: Int, next: Int): ByteArray {
        val to = ByteArray(from.size)
        for (line in 0 until lines) {
            var done = 0
            for (i in 0 until length) {
                if (from[line * nextLine + i * next].toInt() == 0) continue
                val end = min(length, i + by + 1)
                for (k in max(done, i - by) until end) to[line * nextLine + k * next] = 1
                done = end
            }
        }
        return to
    }
    return spread(spread(mask, h, w, w, 1), w, 1, h, w)
}

/** Share of the pixels selected in either mask that are selected in both, from 0 to 1. */
fun maskAgreement(a: ByteArray, b: ByteArray): Double {
    val both = a.indices.count { a[it].toInt() != 0 && b[it].toInt() != 0 }
    val either = a.indices.count { a[it].toInt() != 0 || b[it].toInt() != 0 }
    return if (either == 0) 1.0 else both.toDouble() / either
}
