package core.document

import core.IntRect
import core.LRect
import core.intersect
import core.layer.flipRect
import core.layer.rotateRect
import kotlin.math.min

/** Rotations are by 90 degrees. */
enum class Turn(val swapsSides: Boolean) {
    RIGHT(true), LEFT(true), FLIP_HORIZONTAL(false), FLIP_VERTICAL(false);

    /** Where a layer ends up in a w×h document that is turned. */
    fun place(r: LRect, w: Double, h: Double): LRect = when (this) {
        RIGHT -> rotateRect(r, true, w, h)
        LEFT -> rotateRect(r, false, w, h)
        FLIP_HORIZONTAL -> flipRect(r, true, w, h)
        FLIP_VERTICAL -> flipRect(r, false, w, h)
    }

    /** The part of a w×h source that ends up in `target`. */
    fun source(target: IntRect, w: Int, h: Int): IntRect = when (this) {
        RIGHT -> IntRect(target.y, h - target.x - target.w, target.h, target.w)
        LEFT -> IntRect(w - target.y - target.h, target.x, target.h, target.w)
        FLIP_HORIZONTAL -> target.copy(x = w - target.x - target.w)
        FLIP_VERTICAL -> target.copy(y = h - target.y - target.h)
    }
}

internal fun turnPixels(from: PixelSurface, to: PixelSurface, turn: Turn) {
    val rows = 256
    for (top in 0 until to.height step rows) {
        val target = IntRect(0, top, to.width, min(rows, to.height - top))
        val part = turn.source(target, from.width, from.height)
        val pixels = from.read(part)
        val out = ByteArray(pixels.size)
        for (y in 0 until target.h) for (x in 0 until target.w) {
            val i = when (turn) {
                Turn.RIGHT -> (part.h - 1 - x) * part.w + y
                Turn.LEFT -> x * part.w + part.w - 1 - y
                Turn.FLIP_HORIZONTAL -> y * part.w + part.w - 1 - x
                Turn.FLIP_VERTICAL -> (part.h - 1 - y) * part.w + x
            } * 4
            val o = (y * target.w + x) * 4
            for (c in 0..3) out[o + c] = pixels[i + c]
        }
        to.write(target, out)
    }
}

/** Where the opened image lies in the document now, after `turns` of its pixels. It goes along with the layer it was opened into. */
data class OriginalPlace(val place: LRect, val turns: List<Turn> = emptyList())

/** `image` placed as `at` says, in pixels that start at (`left`, `top`) of the document. Transparent where it has no pixels. */
internal class PlacedOriginal(
    image: PixelSurface,
    at: OriginalPlace,
    private val left: Int,
    private val top: Int,
    override val width: Int,
    override val height: Int,
) : PixelSurface {
    private val layer = Layer(0, "", Turned(image, at.turns), at.place)

    override fun read(area: IntRect) = composite(listOf(layer), IntRect(area.x + left, area.y + top, area.w, area.h))

    override fun write(area: IntRect, pixels: ByteArray) = throw UnsupportedOperationException()
}

/** `image` after `turns`, read a part at a time. */
private class Turned(private val image: PixelSurface, private val turns: List<Turn>) : PixelSurface {
    /** Width and height before each turn. */
    private val sizes = turns.runningFold(image.width to image.height) { (w, h), turn -> if (turn.swapsSides) h to w else w to h }
    override val width = sizes.last().first
    override val height = sizes.last().second

    override fun read(area: IntRect): ByteArray {
        var r = area
        for (i in turns.indices.reversed()) r = turns[i].source(r, sizes[i].first, sizes[i].second)
        var pixels = Buffer(r.w, r.h)
        intersect(r, IntRect(0, 0, image.width, image.height))?.let { part ->
            val inside = image.read(part)
            for (y in 0 until part.h) {
                inside.copyInto(pixels.data, ((part.y - r.y + y) * r.w + part.x - r.x) * 4, y * part.w * 4, (y + 1) * part.w * 4)
            }
        }
        for (turn in turns) {
            val to = if (turn.swapsSides) Buffer(pixels.height, pixels.width) else Buffer(pixels.width, pixels.height)
            turnPixels(pixels, to, turn)
            pixels = to
        }
        return pixels.data
    }

    override fun write(area: IntRect, pixels: ByteArray) = throw UnsupportedOperationException()
    private class Buffer(override val width: Int, override val height: Int) : PixelSurface {
        val data = ByteArray(width * height * 4)

        override fun read(area: IntRect) = ByteArray(area.w * area.h * 4).also {
            for (y in 0 until area.h) {
                val from = ((area.y + y) * width + area.x) * 4
                data.copyInto(it, y * area.w * 4, from, from + area.w * 4)
            }
        }

        override fun write(area: IntRect, pixels: ByteArray) {
            for (y in 0 until area.h) pixels.copyInto(data, ((area.y + y) * width + area.x) * 4, y * area.w * 4, (y + 1) * area.w * 4)
        }
    }
}
