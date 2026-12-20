package core.brush

import kotlin.math.hypot

data class DabPoint(val x: Double, val y: Double, val pressure: Double)

/**
 * Positions of brush dabs along a stroke: one every `step(pressure)` pixels, with the remainder
 * carried over between segments so spacing stays even however the pointer samples arrive. A pen that
 * is pressed harder in place adds a dab there.
 */
class DabSpacer(private val step: (pressure: Double) -> Double) {
    var lastPoint: DabPoint? = null
        private set

    /** Distance travelled since the last dab. */
    private var carry = 0.0

    /** The largest pressure at the last point. */
    private var peak = 0.0

    fun begin(p: DabPoint): List<DabPoint> {
        lastPoint = p
        carry = 0.0
        peak = p.pressure
        return listOf(p)
    }

    fun to(p: DabPoint): List<DabPoint> {
        val from = lastPoint ?: return begin(p)
        val dx = p.x - from.x
        val dy = p.y - from.y
        val dist = hypot(dx, dy)
        if (dist == 0.0) return if (p.pressure > peak) begin(p) else emptyList()
        val out = mutableListOf<DabPoint>()
        // Positions are distances along this segment; the previous dab lies `carry` before its start.
        var lastPos = -carry
        var t = lastPos + step(from.pressure)
        while (t <= dist) {
            val k = t / dist
            val q = DabPoint(from.x + dx * k, from.y + dy * k, from.pressure + (p.pressure - from.pressure) * k)
            out.add(q)
            lastPos = t
            t = lastPos + step(q.pressure)
        }
        carry = dist - lastPos
        lastPoint = p
        peak = p.pressure
        return out
    }
}
