package core.brush

import core.IntRect
import core.document.PixelSurface
import kotlin.math.ceil
import kotlin.math.floor

/** 16 bits, because dabs of 1% flow would get lost in the rounding of 8. */
private const val FULL = 65535.0

private fun ShortArray.share(i: Int) = (this[i].toInt() and 0xFFFF) / FULL

private fun ShortArray.setShare(i: Int, value: Double) {
    this[i] = (value * FULL + 0.5).toInt().toShort()
}

private fun ByteArray.level(i: Int) = this[i].toInt() and 255

private fun level(value: Double): Byte = (value + 0.5).toInt().coerceIn(0, 255).toByte()

/**
 * Brush, or eraser without a colour. Dabs build up to full cover by `flow`, and the whole stroke is
 * laid over the old pixels by `opacity`, so crossing itself never exceeds the opacity. `color` is
 * red, green and blue in the colour space of the surface.
 */
class BrushStroke(surface: PixelSurface, tip: Tip, clip: Clip?, color: IntArray?) : PaintStroke<ShortArray>(surface, tip, clip) {
    private val paint = if (color == null) IntArray(4) else color + 255

    override fun newState(tile: Tile<ShortArray>) = ShortArray(tile.area.w * tile.area.h)

    override fun paint(state: ShortArray, i: Int, x: Int, y: Int, strength: Double) {
        val old = state.share(i)
        state.setShare(i, old + (1 - old) * strength * tip.flow)
    }

    override fun result(tile: Tile<ShortArray>, state: ShortArray, i: Int, out: ByteArray, o: Int) {
        val cover = state.share(i) * tip.opacity
        for (c in 0..3) out[o + c] = level(paint[c] * cover + tile.before.level(i * 4 + c) * (1 - cover))
    }
}

/** Eraser that brings back the pixels of `source`, which has the size of the surface, the way [BrushStroke] lays on a colour. */
class RestoreStroke(surface: PixelSurface, tip: Tip, clip: Clip?, private val source: PixelSurface) :
    PaintStroke<RestoreStroke.Cover>(surface, tip, clip) {
    class Cover(val shares: ShortArray, val source: ByteArray)

    override fun newState(tile: Tile<Cover>) = Cover(ShortArray(tile.area.w * tile.area.h), source.read(tile.area))

    override fun paint(state: Cover, i: Int, x: Int, y: Int, strength: Double) {
        val old = state.shares.share(i)
        state.shares.setShare(i, old + (1 - old) * strength * tip.flow)
    }

    override fun result(tile: Tile<Cover>, state: Cover, i: Int, out: ByteArray, o: Int) {
        val cover = state.shares.share(i) * tip.opacity
        for (c in 0..3) out[o + c] = level(state.source.level(i * 4 + c) * cover + tile.before.level(i * 4 + c) * (1 - cover))
    }
}

/**
 * Copies pixels that lie (`dx`, `dy`) away, as they were before the stroke. They come from the
 * surface itself or from `source`, which gets the untouched surface and the area to read.
 */
class CloneStroke(
    surface: PixelSurface,
    tip: Tip,
    clip: Clip?,
    private val dx: Int,
    private val dy: Int,
    private val source: ((PixelSurface, IntRect) -> ByteArray)? = null,
) : PaintStroke<ShortArray>(surface, tip, clip) {
    private var area = IntRect(0, 0, 0, 0)
    private var pixels = ByteArray(0)

    override fun newState(tile: Tile<ShortArray>) = ShortArray(tile.area.w * tile.area.h * 4)

    override fun prepare(dab: DabPoint, area: IntRect) {
        this.area = area
        val from = IntRect(area.x + dx, area.y + dy, area.w, area.h)
        pixels = source?.invoke(untouched, from) ?: untouched.read(from)
    }

    override fun paint(state: ShortArray, i: Int, x: Int, y: Int, strength: Double) {
        val from = ((y - area.y) * area.w + x - area.x) * 4
        val amount = strength * tip.flow
        val rest = 1 - pixels.level(from + 3) / 255.0 * amount
        for (c in 0..3) state.setShare(i * 4 + c, pixels.level(from + c) / 255.0 * amount + state.share(i * 4 + c) * rest)
    }

    override fun result(tile: Tile<ShortArray>, state: ShortArray, i: Int, out: ByteArray, o: Int) {
        val rest = 1 - state.share(i * 4 + 3) * tip.opacity
        for (c in 0..3) out[o + c] = level(state.share(i * 4 + c) * 255 * tip.opacity + tile.before.level(i * 4 + c) * rest)
    }
}

/**
 * Each dab drags along the paint under the dab before it by `wetness`, then adds the brush colour
 * by `mix`. The first dab has nothing to drag yet.
 */
class WetStroke(
    surface: PixelSurface,
    tip: Tip,
    clip: Clip?,
    private val color: IntArray,
    private val wetness: Double,
    private val mix: Double,
) : PaintStroke<ByteArray>(surface, tip, clip) {
    private var last: DabPoint? = null
    private var area = IntRect(0, 0, 0, 0)
    private var dragged: ByteArray? = null

    override fun newState(tile: Tile<ByteArray>) = tile.before.copyOf()

    override fun prepare(dab: DabPoint, area: IntRect) {
        this.area = area
        val from = last
        last = dab
        dragged = if (from == null || wetness == 0.0) null else shifted(area, from.x - dab.x, from.y - dab.y)
    }

    /** The current pixels that lie (`dx`, `dy`) away from those of `area`, interpolated. */
    private fun shifted(area: IntRect, dx: Double, dy: Double): ByteArray {
        val x0 = floor(dx).toInt()
        val y0 = floor(dy).toInt()
        val fx = dx - x0
        val fy = dy - y0
        val w = area.w + ceil(fx).toInt()
        val now = gather(IntRect(area.x + x0, area.y + y0, w, area.h + ceil(fy).toInt())) { it.state ?: it.before }
        if (fx == 0.0 && fy == 0.0) return now
        val right = if (fx > 0) 4 else 0
        val below = if (fy > 0) w * 4 else 0
        val out = ByteArray(area.w * area.h * 4)
        for (y in 0 until area.h) for (x in 0 until area.w) for (c in 0..3) {
            val i = (y * w + x) * 4 + c
            val top = now.level(i) * (1 - fx) + now.level(i + right) * fx
            val bottom = now.level(i + below) * (1 - fx) + now.level(i + below + right) * fx
            out[(y * area.w + x) * 4 + c] = level(top * (1 - fy) + bottom * fy)
        }
        return out
    }

    override fun paint(state: ByteArray, i: Int, x: Int, y: Int, strength: Double) {
        val drag = strength * wetness * tip.opacity
        val add = strength * mix * tip.flow * tip.opacity
        val from = ((y - area.y) * area.w + x - area.x) * 4
        val paint = dragged
        val rest = if (paint == null) 1.0 else 1 - paint.level(from + 3) / 255.0 * drag
        for (c in 0..3) {
            val smudged = state.level(i * 4 + c) * rest + if (paint == null) 0.0 else paint.level(from + c) * drag
            state[i * 4 + c] = level(smudged * (1 - add) + (if (c == 3) 255 else color[c]) * add)
        }
    }

    override fun result(tile: Tile<ByteArray>, state: ByteArray, i: Int, out: ByteArray, o: Int) {
        state.copyInto(out, o, i * 4, i * 4 + 4)
    }
}

/** Red, green and blue on average, weighted by opacity; null when everything is transparent. */
fun averageColor(pixels: ByteArray): IntArray? {
    val sums = LongArray(4)
    for (i in pixels.indices) sums[i % 4] += pixels.level(i).toLong()
    if (sums[3] == 0L) return null
    // Premultiplied values already carry the weight.
    return IntArray(3) { ((sums[it] * 255 + sums[3] / 2) / sums[3]).toInt().coerceAtMost(255) }
}
