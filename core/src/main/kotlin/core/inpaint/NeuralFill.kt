package core.inpaint

import core.IntRect
import core.mask.maskBounds
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Width and height of the image MI-GAN works on. */
const val NEURAL_SIDE = 512

private const val FEATHER = 3
private const val PLANE = NEURAL_SIDE * NEURAL_SIDE

/**
 * The square around the selected pixels that a model gets to see, or null when nothing is selected. It has
 * the same margins as Smart Patch, but at least the size of the model. At the border of the image it is moved, not cut.
 */
fun neuralRegion(mask: ByteArray, w: Int, h: Int): FillRegion? {
    val hole = maskBounds(mask, w, h) ?: return null
    val side = max(NEURAL_SIDE, (max(hole.w, hole.h) * (1 + 2 * DEFAULT_MARGIN_FACTOR)).roundToInt())
    val areaW = min(side, w)
    val areaH = min(side, h)
    val x = (hole.x + hole.w / 2 - areaW / 2).coerceIn(0, w - areaW)
    val y = (hole.y + hole.h / 2 - areaH / 2).coerceIn(0, h - areaH)
    val out = ByteArray(areaW * areaH)
    for (row in 0 until areaH) {
        val from = (y + row) * w + x
        mask.copyInto(out, row * areaW, from, from + areaW)
    }
    return FillRegion(IntRect(x, y, areaW, areaH), out)
}

/**
 * The input of MI-GAN for a w×h RGBA image: one plane with 0.5 for pixels to keep and -0.5 for pixels
 * to make up, then red, green and blue from -1 to 1, with 0 where the pixel is made up. An image that
 * is not square is centred, and the model makes up the rest of the square.
 *
 * @throws NotEnoughSurroundingsException when there is no pixel to keep
 */
fun neuralInput(rgba: ByteArray, w: Int, h: Int, hole: ByteArray, isCancelled: () -> Boolean = { false }): FloatArray {
    val side = max(w, h)
    val left = (side - w) / 2
    val top = (side - h) / 2
    val weights = scaleWeights(side, NEURAL_SIDE)
    val color = FloatArray(3 * PLANE)
    val madeUp = BooleanArray(PLANE)
    val row = FloatArray(3 * NEURAL_SIDE)
    val rowMadeUp = BooleanArray(NEURAL_SIDE)
    for (sy in 0 until side) {
        if (isCancelled()) throw CancellationException("cancelled")
        val y = sy - top
        row.fill(0f)
        rowMadeUp.fill(false)
        for (tx in 0 until NEURAL_SIDE) {
            val across = weights[tx]
            for (k in across.values.indices) {
                val x = across.start + k - left
                val i = y * w + x
                if (y !in 0 until h || x !in 0 until w || hole[i].toInt() != 0 || rgba[i * 4 + 3].toInt() == 0) {
                    rowMadeUp[tx] = true
                    break
                }
                for (c in 0..2) row[c * NEURAL_SIDE + tx] += (rgba[i * 4 + c].toInt() and 255) * across.values[k]
            }
        }
        val scale = NEURAL_SIDE.toDouble() / side
        val reach = max(1.0, scale) + 1
        val firstRow = floor(sy * scale - reach).toInt().coerceAtLeast(0)
        val lastRow = floor((sy + 1) * scale + reach).toInt().coerceAtMost(NEURAL_SIDE - 1)
        for (ty in firstRow..lastRow) {
            val down = weights[ty]
            val weight = down.values.getOrNull(sy - down.start) ?: continue
            for (tx in 0 until NEURAL_SIDE) {
                val t = ty * NEURAL_SIDE + tx
                if (rowMadeUp[tx]) madeUp[t] = true
                for (c in 0..2) color[c * PLANE + t] += row[c * NEURAL_SIDE + tx] * weight
            }
        }
    }
    if (madeUp.all { it }) throw NotEnoughSurroundingsException()
    val out = FloatArray(4 * PLANE)
    for (t in 0 until PLANE) {
        out[t] = if (madeUp[t]) -0.5f else 0.5f
        if (!madeUp[t]) for (c in 0..2) out[(c + 1) * PLANE + t] = color[c * PLANE + t] / 127.5f - 1
    }
    return out
}

/**
 * Puts what the model returned for [neuralInput] into the hole. Its red, green and blue planes go from
 * -1 to 1. The outermost pixels of the hole fade into it; pixels outside the hole stay as they are.
 */
fun neuralResult(rgba: ByteArray, w: Int, h: Int, hole: ByteArray, output: FloatArray): ByteArray {
    val side = max(w, h)
    val left = (side - w) / 2
    val top = (side - h) / 2
    val depth = holeDepth(hole, w, h)
    val scale = NEURAL_SIDE.toFloat() / side
    val out = rgba.copyOf()
    for (y in 0 until h) {
        val fy = ((y + top + 0.5f) * scale - 0.5f).coerceIn(0f, NEURAL_SIDE - 1f)
        val y0 = fy.toInt()
        val y1 = min(y0 + 1, NEURAL_SIDE - 1)
        for (x in 0 until w) {
            val i = y * w + x
            if (hole[i].toInt() == 0) continue
            val fx = ((x + left + 0.5f) * scale - 0.5f).coerceIn(0f, NEURAL_SIDE - 1f)
            val x0 = fx.toInt()
            val x1 = min(x0 + 1, NEURAL_SIDE - 1)
            val share = depth[i].toFloat() / (FEATHER + 1)
            for (c in 0..3) {
                val made = if (c == 3) 255f else {
                    fun at(px: Int, py: Int) = output[c * PLANE + py * NEURAL_SIDE + px]
                    val upper = at(x0, y0) + (at(x1, y0) - at(x0, y0)) * (fx - x0)
                    val lower = at(x0, y1) + (at(x1, y1) - at(x0, y1)) * (fx - x0)
                    (upper + (lower - upper) * (fy - y0) + 1) * 127.5f
                }
                val before = (rgba[i * 4 + c].toInt() and 255).toFloat()
                out[i * 4 + c] = (before + (made - before) * share).roundToInt().coerceIn(0, 255).toByte()
            }
        }
    }
    return out
}

/** How many pixels each pixel of the hole is away from the pixels around it, up to FEATHER + 1. */
private fun holeDepth(hole: ByteArray, w: Int, h: Int): ByteArray {
    val depth = ByteArray(hole.size) { if (hole[it].toInt() != 0) (FEATHER + 1).toByte() else 0 }
    for (level in 1..FEATHER) {
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (depth[i] <= level) continue
            val touches = (max(0, y - 1)..min(h - 1, y + 1)).any { ny ->
                (max(0, x - 1)..min(w - 1, x + 1)).any { nx -> depth[ny * w + nx].toInt() == level - 1 }
            }
            if (touches) depth[i] = level.toByte()
        }
    }
    return depth
}

internal class Weights(val start: Int, val values: FloatArray)

/** For each of `to` pixels, the pixels of a row of `from` it is made of. Averages when scaling down, interpolates when scaling up. */
internal fun scaleWeights(from: Int, to: Int): List<Weights> {
    val scale = from.toDouble() / to
    val radius = max(1.0, scale)
    return List(to) { t ->
        val center = (t + 0.5) * scale - 0.5
        val used = (floor(center - radius).toInt()..floor(center + radius).toInt() + 1)
            .filter { it in 0 until from && abs(it - center) < radius - 1e-6 }
        val raw = used.map { 1 - abs(it - center) / radius }
        val sum = raw.sum()
        Weights(used.first(), FloatArray(raw.size) { (raw[it] / sum).toFloat() })
    }
}
