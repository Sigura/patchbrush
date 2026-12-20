package core.inpaint

import core.IntRect
import core.Point
import core.mask.maskBounds
import core.mask.strokeBounds
import core.mask.strokeMask
import kotlin.math.max
import kotlin.math.min

/** A round brush path in image coordinates. `shares` has the width at each point as a share of `diameter`; null is full width. */
class Stroke(val points: List<Point>, val diameter: Double, val shares: List<Double>? = null)

/** The part of an image one fill works on; `hole` has one byte per pixel of `area`. */
class FillRegion(val area: IntRect, val hole: ByteArray)

/**
 * The fills that rebuild everything under `strokes` in a w×h image. Strokes whose surroundings
 * overlap share a region, so no fill copies from another's hole, and distant spots stay small fills.
 */
fun strokeRegions(strokes: List<Stroke>, w: Int, h: Int, marginFactor: Double = DEFAULT_MARGIN_FACTOR): List<FillRegion> {
    val groups = mutableListOf<IntRect>()
    for (stroke in strokes) {
        var bounds = strokeBounds(stroke.points, stroke.diameter, w, h, stroke.shares) ?: continue
        while (true) {
            val area = contextRect(bounds, w, h, marginFactor = marginFactor)
            val near = groups.filter { overlap(area, contextRect(it, w, h, marginFactor = marginFactor)) }
            if (near.isEmpty()) break
            groups.removeAll(near)
            bounds = near.fold(bounds, ::union)
        }
        groups.add(bounds)
    }
    return groups.mapNotNull { bounds ->
        val area = contextRect(bounds, w, h, marginFactor = marginFactor)
        val hole = ByteArray(area.w * area.h)
        for (stroke in strokes) {
            val path = stroke.points.map { Point(it.x - area.x, it.y - area.y) }
            if (strokeBounds(path, stroke.diameter, area.w, area.h, stroke.shares) == null) continue
            val mask = strokeMask(path, stroke.diameter, area.w, area.h, stroke.shares)
            for (i in hole.indices) if (mask[i].toInt() != 0) hole[i] = 1
        }
        if (hole.all { it.toInt() == 0 }) null else FillRegion(area, hole)
    }
}

/** The fill that rebuilds the selected pixels of a w×h mask, or null when nothing is selected. */
fun maskRegion(mask: ByteArray, w: Int, h: Int, marginFactor: Double = DEFAULT_MARGIN_FACTOR): FillRegion? {
    val area = contextRect(maskBounds(mask, w, h) ?: return null, w, h, marginFactor = marginFactor)
    val hole = ByteArray(area.w * area.h)
    for (y in 0 until area.h) {
        val from = (area.y + y) * w + area.x
        mask.copyInto(hole, y * area.w, from, from + area.w)
    }
    return FillRegion(area, hole)
}

private fun overlap(a: IntRect, b: IntRect) =
    a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h

private fun union(a: IntRect, b: IntRect): IntRect {
    val x = min(a.x, b.x)
    val y = min(a.y, b.y)
    return IntRect(x, y, max(a.x + a.w, b.x + b.w) - x, max(a.y + a.h, b.y + b.h) - y)
}
