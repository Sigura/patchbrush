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

/** A crop or a turn of the whole document. In order, they say where a pixel of the opened image is now. */
sealed class Reshape {
    data class Cut(val area: IntRect) : Reshape()

    /** `width` and `height` are those of the document before the turn. */
    data class Turned(val turn: Turn, val width: Int, val height: Int) : Reshape()
}

/**
 * `image` as cropped and turned by `reshapes`, in pixels of the document that start at (`left`, `top`).
 * Transparent where the image has no pixels.
 */
internal class Reshaped(
    private val image: PixelSurface,
    private val reshapes: List<Reshape>,
    private val left: Int,
    private val top: Int,
    override val width: Int,
    override val height: Int,
) : PixelSurface {
    override fun read(area: IntRect): ByteArray {
        var r = IntRect(area.x + left, area.y + top, area.w, area.h)
        for (step in reshapes.asReversed()) {
            r = when (step) {
                is Reshape.Cut -> r.copy(x = r.x + step.area.x, y = r.y + step.area.y)
                is Reshape.Turned -> step.turn.source(r, step.width, step.height)
            }
        }
        var pixels = Buffer(r.w, r.h)
        intersect(r, IntRect(0, 0, image.width, image.height))?.let { part ->
            val inside = image.read(part)
            for (y in 0 until part.h) {
                inside.copyInto(pixels.data, ((part.y - r.y + y) * r.w + part.x - r.x) * 4, y * part.w * 4, (y + 1) * part.w * 4)
            }
        }
        for (step in reshapes) if (step is Reshape.Turned) {
            val to = if (step.turn.swapsSides) Buffer(pixels.height, pixels.width) else Buffer(pixels.width, pixels.height)
            turnPixels(pixels, to, step.turn)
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
