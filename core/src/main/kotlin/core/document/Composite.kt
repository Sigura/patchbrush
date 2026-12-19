package core.document

import core.IntRect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** The visible layers drawn over each other: premultiplied RGBA of `area` in document coordinates. */
fun composite(layers: List<Layer<*>>, area: IntRect): ByteArray {
    val out = ByteArray(area.w * area.h * 4)
    for (layer in layers) if (layer.visible) draw(layer, area, out)
    return out
}

private fun draw(layer: Layer<*>, area: IntRect, out: ByteArray) {
    val across = Axis(layer.place.x, layer.place.w, layer.surface.width, area.x, area.w)
    val down = Axis(layer.place.y, layer.place.h, layer.surface.height, area.y, area.h)
    if (across.count == 0 || down.count == 0) return
    val part = IntRect(across.from, down.from, across.size, down.size)
    val source = layer.surface.read(part)
    val pixels = if (across.exact && down.exact) source else resample(source, part.w, across, down)
    for (y in 0 until down.count) {
        var o = ((down.start + y) * area.w + across.start) * 4
        var i = y * across.count * 4
        repeat(across.count) {
            val rest = 255 - (pixels[i + 3].toInt() and 255)
            for (c in 0..3) {
                val under = out[o + c].toInt() and 255
                out[o + c] = min(255, (pixels[i + c].toInt() and 255) + (under * rest + 127) / 255).toByte()
            }
            o += 4
            i += 4
        }
    }
}

/**
 * Maps `count` pixels of the output, the first being `start`, to source pixels along one axis. A
 * triangle filter interpolates when enlarging and averages when reducing.
 */
private class Axis(place: Double, length: Double, sourceSize: Int, areaStart: Int, areaSize: Int) {
    val exact = length == sourceSize.toDouble() && place == floor(place)
    val start = max(0, ceil(place - areaStart - 0.5).toInt())
    val count = max(0, min(areaSize, ceil(place + length - areaStart - 0.5).toInt()) - start)
    private val first = IntArray(count)
    private val weights: Array<FloatArray>

    init {
        val scale = sourceSize / length
        val reach = max(1.0, scale)
        weights = Array(count) { i ->
            val centre = (areaStart + start + i + 0.5 - place) * scale
            val low = floor(centre - reach).toInt().coerceIn(0, sourceSize - 1)
            val high = ceil(centre + reach).toInt().coerceIn(low, sourceSize - 1)
            val w = FloatArray(high - low + 1) { max(0.0, 1 - abs(low + it + 0.5 - centre) / reach).toFloat() }
            val from = w.indexOfFirst { it > 0 }
            val used = w.copyOfRange(from, w.indexOfLast { it > 0 } + 1)
            val sum = used.sum()
            first[i] = low + from
            FloatArray(used.size) { used[it] / sum }
        }
    }

    /** The source pixels that are used at all. */
    val from = first.minOrNull() ?: 0
    val size = (0 until count).maxOfOrNull { first[it] + weights[it].size - from } ?: 0

    inline fun each(i: Int, use: (Int, Float) -> Unit) {
        val w = weights[i]
        for (k in w.indices) use(first[i] - from + k, w[k])
    }
}

private fun resample(source: ByteArray, sourceWidth: Int, across: Axis, down: Axis): ByteArray {
    val rowSize = across.count * 4
    val rows = FloatArray(down.size * rowSize)
    for (y in 0 until down.size) for (x in 0 until across.count) {
        val o = y * rowSize + x * 4
        across.each(x) { sx, w ->
            val i = (y * sourceWidth + sx) * 4
            for (c in 0..3) rows[o + c] += (source[i + c].toInt() and 255) * w
        }
    }
    val out = ByteArray(down.count * rowSize)
    val sum = FloatArray(rowSize)
    for (y in 0 until down.count) {
        sum.fill(0f)
        down.each(y) { sy, w -> for (i in 0 until rowSize) sum[i] += rows[sy * rowSize + i] * w }
        for (i in 0 until rowSize) out[y * rowSize + i] = (sum[i] + 0.5f).toInt().coerceIn(0, 255).toByte()
    }
    return out
}
