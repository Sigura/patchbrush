package core.brush

import core.LRect
import core.Point
import core.layer.unionRect

/** What the discs around these points from `from` on cover, with everything between them; null without points. */
fun strokeBounds(points: List<Point>, radii: List<Double>, from: Int = 0): LRect? {
    var all: LRect? = null
    for (i in from until points.size) {
        val p = points[i]
        val r = radii[i]
        val disc = LRect(p.x - r, p.y - r, 2 * r, 2 * r)
        all = all?.let { unionRect(it, disc) } ?: disc
    }
    return all
}
