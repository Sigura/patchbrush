package core

import kotlin.math.max
import kotlin.math.min

data class IntRect(val x: Int, val y: Int, val w: Int, val h: Int)

data class LRect(val x: Double, val y: Double, val w: Double, val h: Double)

data class Point(val x: Double, val y: Double)

fun intersect(a: IntRect, b: IntRect): IntRect? {
    val x = max(a.x, b.x)
    val y = max(a.y, b.y)
    val w = min(a.x + a.w, b.x + b.w) - x
    val h = min(a.y + a.h, b.y + b.h) - y
    return if (w > 0 && h > 0) IntRect(x, y, w, h) else null
}
