package core.document

import core.IntRect
import core.LRect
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
