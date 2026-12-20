/** Geometry of layer placement: rectangles in image coordinates (x, y = top-left). */
package core.layer

import core.LRect
import core.Point
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class Corner(private val right: Boolean, private val bottom: Boolean) {
    NW(false, false), NE(true, false), SE(true, true), SW(false, true);

    fun on(r: LRect) = Point(if (right) r.x + r.w else r.x, if (bottom) r.y + r.h else r.y)
}

/**
 * Rectangle after dragging `corner` of `start` to (px, py) with the opposite corner fixed.
 * `keepAspect` keeps start's aspect ratio, following the axis that moved further. Sides stay ≥ 1.
 */
fun resizeByCorner(start: LRect, corner: Corner, px: Double, py: Double, keepAspect: Boolean): LRect {
    val west = corner == Corner.NW || corner == Corner.SW
    val north = corner == Corner.NW || corner == Corner.NE
    val ax = if (west) start.x + start.w else start.x
    val ay = if (north) start.y + start.h else start.y
    var w = max(1.0, if (west) ax - px else px - ax)
    var h = max(1.0, if (north) ay - py else py - ay)
    if (keepAspect) {
        val s = max(w / start.w, h / start.h)
        w = max(1.0, start.w * s)
        h = max(1.0, start.h * s)
    }
    return LRect(if (west) ax - w else ax, if (north) ay - h else ay, w, h)
}

/** Uniform scale ≤ 1 that makes w×h fit into maxW×maxH. */
fun fitScale(w: Double, h: Double, maxW: Double, maxH: Double): Double = min(1.0, min(maxW / w, maxH / h))

/**
 * Where a new w×h layer goes: around `at`, or in the middle of the document. It is made smaller when
 * it is larger than the document, and its centre stays inside.
 */
fun pastedPlace(w: Int, h: Int, docW: Int, docH: Int, at: Point? = null): LRect {
    val scale = fitScale(w.toDouble(), h.toDouble(), docW.toDouble(), docH.toDouble())
    val x = at?.x?.coerceIn(0.0, docW.toDouble()) ?: (docW / 2.0)
    val y = at?.y?.coerceIn(0.0, docH.toDouble()) ?: (docH / 2.0)
    return LRect((x - w * scale / 2).roundToInt().toDouble(), (y - h * scale / 2).roundToInt().toDouble(), w * scale, h * scale)
}

fun flipRect(r: LRect, horizontal: Boolean, docW: Double, docH: Double): LRect =
    if (horizontal) r.copy(x = docW - r.x - r.w) else r.copy(y = docH - r.y - r.h)

/** Placement after rotating a docW×docH document by 90°; the rotated document is docH×docW. */
fun rotateRect(r: LRect, clockwise: Boolean, docW: Double, docH: Double): LRect =
    if (clockwise) LRect(docH - r.y - r.h, r.x, r.h, r.w) else LRect(r.y, docW - r.x - r.w, r.h, r.w)

fun intersectRect(a: LRect, b: LRect): LRect? {
    val x = max(a.x, b.x)
    val y = max(a.y, b.y)
    val x1 = min(a.x + a.w, b.x + b.w)
    val y1 = min(a.y + a.h, b.y + b.h)
    return if (x1 > x && y1 > y) LRect(x, y, x1 - x, y1 - y) else null
}

fun unionRect(a: LRect, b: LRect): LRect {
    val x = min(a.x, b.x)
    val y = min(a.y, b.y)
    return LRect(x, y, max(a.x + a.w, b.x + b.w) - x, max(a.y + a.h, b.y + b.h) - y)
}

/** Smallest power of two that brings w×h down to `maxSide` per side and `maxPixels` in total. */
fun sampleSize(w: Int, h: Int, maxSide: Int, maxPixels: Long): Int {
    var s = 1
    while (max(w, h) / s > maxSide || (w / s).toLong() * (h / s) > maxPixels) s *= 2
    return s
}
