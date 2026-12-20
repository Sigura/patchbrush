package core.layer

import core.IntRect
import core.LRect
import core.Point
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Which edges a handle moves: -1 is left or top, 1 is right or bottom, 0 leaves the axis alone. */
enum class CropHandle(val dx: Int, val dy: Int) {
    NW(-1, -1), N(0, -1), NE(1, -1), E(1, 0), SE(1, 1), S(0, 1), SW(-1, 1), W(-1, 0);

    fun on(r: LRect) = Point(r.x + r.w * (dx + 1) / 2, r.y + r.h * (dy + 1) / 2)
}

/** The largest frame of this ratio (width / height) inside `r`, around the same centre. */
fun fitRatio(r: LRect, ratio: Double?): LRect {
    if (ratio == null) return r
    val w = min(r.w, r.h * ratio)
    val h = w / ratio
    return LRect(r.x + (r.w - w) / 2, r.y + (r.h - h) / 2, w, h)
}

/** `r` moved by (dx, dy), but not out of a w×h document. */
fun moveFrame(r: LRect, dx: Double, dy: Double, w: Double, h: Double) =
    r.copy(x = (r.x + dx).coerceIn(0.0, max(0.0, w - r.w)), y = (r.y + dy).coerceIn(0.0, max(0.0, h - r.h)))

/** `r` moved by a share of the document, along the axis where it has more room. */
fun slideFrame(r: LRect, share: Double, w: Double, h: Double) =
    if (w - r.w > h - r.h) moveFrame(r, share * w, 0.0, w, h) else moveFrame(r, 0.0, share * h, w, h)

/** A square in the middle of a w×h document, a fifth of its shorter side. */
fun middleFrame(w: Double, h: Double) = (min(w, h) / 5).let { LRect((w - it) / 2, (h - it) / 2, it, it) }

/** `r` with its sides multiplied by (fx, fy) around its centre, at least 1% of the shorter side of the document and inside it. */
fun scaleFrame(r: LRect, fx: Double, fy: Double, w: Double, h: Double): LRect {
    val least = min(w, h) / 100
    val width = (r.w * fx).coerceIn(least, w)
    val height = (r.h * fy).coerceIn(least, h)
    return moveFrame(LRect(r.x + (r.w - width) / 2, r.y + (r.h - height) / 2, width, height), 0.0, 0.0, w, h)
}

/**
 * The frame after dragging a handle of `start` to (px, py). The opposite side or corner stays, and a
 * side handle with a ratio grows the other axis around its middle. The frame stays in the document
 * and at least one pixel large.
 */
fun resizeFrame(start: LRect, handle: CropHandle, px: Double, py: Double, ratio: Double?, w: Double, h: Double): LRect {
    val across = Span(start.x, start.w, handle.dx, px, w)
    val down = Span(start.y, start.h, handle.dy, py, h)
    var width = across.length
    var height = down.length
    if (ratio != null) {
        width = when {
            handle.dy == 0 -> width
            handle.dx == 0 -> height * ratio
            else -> min(width, height * ratio)
        }
        width = min(width, min(across.room, down.room * ratio))
        height = width / ratio
    }
    return LRect(across.start(width), down.start(height), width, height)
}

/** One axis of a frame whose `side` is dragged to `to`. */
private class Span(private val from: Double, size: Double, private val side: Int, to: Double, limit: Double) {
    private val fixed = if (side < 0) from + size else from
    private val middle = from + size / 2

    /** The most the frame can take without leaving the document. */
    val room = when {
        side < 0 -> fixed
        side > 0 -> limit - fixed
        else -> 2 * min(middle, limit - middle)
    }
    val length = if (side == 0) size else max(1.0, min(room, (to - fixed) * side))

    fun start(length: Double) = if (side < 0) fixed - length else if (side > 0) fixed else middle - length / 2
}

/**
 * The whole pixels a frame stands for in a w×h document. The size is rounded down to multiples of
 * `snap`, around the middle of the frame. Null when the document is smaller than one multiple.
 */
fun cropResult(frame: LRect, snap: Int, w: Int, h: Int): IntRect? {
    fun size(length: Double, limit: Int) = min((length + 1e-6).let { if (snap == 1) it.roundToInt() else it.toInt() }, limit) / snap * snap
    val cw = max(snap, size(frame.w, w))
    val ch = max(snap, size(frame.h, h))
    if (cw > w || ch > h) return null
    val x = (frame.x + (frame.w - cw) / 2).roundToInt().coerceIn(0, w - cw)
    val y = (frame.y + (frame.h - ch) / 2).roundToInt().coerceIn(0, h - ch)
    return IntRect(x, y, cw, ch)
}

/** The handle whose centre is nearest to `p`, when it is within `reach` on both axes. */
fun handleAt(frame: LRect, p: Point, reach: Double): CropHandle? =
    CropHandle.entries.map { it to it.on(frame) }
        .filter { (_, at) -> abs(at.x - p.x) <= reach && abs(at.y - p.y) <= reach }
        .minByOrNull { (_, at) -> max(abs(at.x - p.x), abs(at.y - p.y)) }?.first
