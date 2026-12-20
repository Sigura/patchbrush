/** Selection masks: one byte per pixel (1 = selected), row-major, in image coordinates. */
package core.mask

import core.IntRect
import core.LRect
import core.Point
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class MaskOp { REPLACE, ADD, SUBTRACT }

private const val STRIP = 256

/** Marks pixels that the fill may enter but has not reached. */
private const val SIMILAR: Byte = 2

/**
 * Contiguous region (4-connected) around (sx, sy) whose pixels differ from the seed pixel by at
 * most `tolerance` in every RGBA channel. `read` returns the RGBA of an area; it is asked for strips,
 * because a whole photo may not fit on the heap.
 */
fun floodFill(w: Int, h: Int, sx: Int, sy: Int, tolerance: Int, read: (IntRect) -> ByteArray): ByteArray {
    val mask = ByteArray(w * h)
    if (sx < 0 || sy < 0 || sx >= w || sy >= h) return mask
    val seed = read(IntRect(sx, sy, 1, 1))
    for (top in 0 until h step STRIP) {
        val strip = read(IntRect(0, top, w, min(STRIP, h - top)))
        for (i in 0 until strip.size / 4) {
            val similar = (0..3).all { abs((strip[i * 4 + it].toInt() and 0xff) - (seed[it].toInt() and 0xff)) <= tolerance }
            if (similar) mask[top * w + i] = SIMILAR
        }
    }
    fun open(i: Int) = mask[i] == SIMILAR
    // Scanline fill: each stack entry is a pixel whose row span is filled and whose neighbours above/below are queued.
    var stack = IntArray(256)
    var size = 0
    stack[size++] = sy * w + sx
    while (size > 0) {
        val i = stack[--size]
        if (!open(i)) continue
        val y = i / w
        val row = y * w
        var x0 = i - row
        while (x0 > 0 && open(row + x0 - 1)) x0--
        var x1 = i - row
        while (x1 < w - 1 && open(row + x1 + 1)) x1++
        mask.fill(1, row + x0, row + x1 + 1)
        for (ny in intArrayOf(y - 1, y + 1)) {
            if (ny < 0 || ny >= h) continue
            var inRun = false
            for (n in ny * w + x0..ny * w + x1) {
                val ok = open(n)
                if (ok && !inRun) {
                    if (size == stack.size) stack = stack.copyOf(size * 2)
                    stack[size++] = n
                }
                inRun = ok
            }
        }
    }
    for (i in mask.indices) if (mask[i] == SIMILAR) mask[i] = 0
    return mask
}

fun rectMask(w: Int, h: Int, r: LRect): ByteArray {
    val mask = ByteArray(w * h)
    val x0 = max(0, r.x.roundToInt())
    val y0 = max(0, r.y.roundToInt())
    val x1 = min(w, (r.x + r.w).roundToInt())
    val y1 = min(h, (r.y + r.h).roundToInt())
    if (x1 > x0) for (y in y0 until y1) mask.fill(1, y * w + x0, y * w + x1)
    return mask
}

/** Even-odd polygon fill; a pixel is inside when its centre is. */
fun polygonMask(w: Int, h: Int, pts: List<Point>): ByteArray {
    val mask = ByteArray(w * h)
    if (pts.size < 3) return mask
    val top = max(0, floor(pts.minOf { it.y }).toInt())
    val bottom = min(h, ceil(pts.maxOf { it.y }).toInt())
    val xs = mutableListOf<Double>()
    for (y in top until bottom) {
        val cy = y + 0.5
        xs.clear()
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            if ((a.y <= cy) == (b.y <= cy)) continue
            xs.add(a.x + ((cy - a.y) / (b.y - a.y)) * (b.x - a.x))
        }
        xs.sort()
        for (i in 0 until xs.size - 1 step 2) {
            // Pixel x is inside when xs[i] <= x + 0.5 < xs[i + 1].
            val x0 = max(0, ceil(xs[i] - 0.5).toInt())
            val x1 = min(w, ceil(xs[i + 1] - 0.5).toInt())
            if (x1 > x0) mask.fill(1, y * w + x0, y * w + x1)
        }
    }
    return mask
}

/**
 * Round-capped, round-joined polyline of width `diameter`, in image coordinates; a pixel is inside
 * when its centre is. A single point gives a disc. Parts outside w×h are cut off. `shares` has the
 * width at each point as a share of `diameter`; it changes evenly in between.
 */
fun strokeMask(points: List<Point>, diameter: Double, w: Int, h: Int, shares: List<Double>? = null): ByteArray {
    val mask = ByteArray(w * h)
    for (i in points.indices) {
        val a = points[max(0, i - 1)]
        val b = points[i]
        val ra = diameter / 2 * (shares?.get(max(0, i - 1)) ?: 1.0)
        val rb = diameter / 2 * (shares?.get(i) ?: 1.0)
        val r = max(ra, rb)
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        val x0 = max(0, floor(min(a.x, b.x) - r).toInt())
        val x1 = min(w, ceil(max(a.x, b.x) + r).toInt())
        val y0 = max(0, floor(min(a.y, b.y) - r).toInt())
        val y1 = min(h, ceil(max(a.y, b.y) + r).toInt())
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val px = x + 0.5 - a.x
                val py = y + 0.5 - a.y
                val along = if (len2 == 0.0) 0.0 else ((px * dx + py * dy) / len2).coerceIn(0.0, 1.0)
                val ex = px - along * dx
                val ey = py - along * dy
                val here = ra + (rb - ra) * along
                // The larger end reaches back beyond the line that the width follows.
                if (ex * ex + ey * ey <= here * here || px * px + py * py <= ra * ra || (px - dx) * (px - dx) + (py - dy) * (py - dy) <= rb * rb) {
                    mask[y * w + x] = 1
                }
            }
        }
    }
    return mask
}

/** Pixels that [strokeMask] can set for the same stroke, or null when it misses w×h. */
fun strokeBounds(points: List<Point>, diameter: Double, w: Int, h: Int, shares: List<Double>? = null): IntRect? {
    if (points.isEmpty()) return null
    val r = diameter / 2 * (shares?.max() ?: 1.0)
    val x0 = max(0.0, floor(points.minOf { it.x } - r)).toInt()
    val y0 = max(0.0, floor(points.minOf { it.y } - r)).toInt()
    val x1 = min(w.toDouble(), ceil(points.maxOf { it.x } + r)).toInt()
    val y1 = min(h.toDouble(), ceil(points.maxOf { it.y } + r)).toInt()
    return if (x1 > x0 && y1 > y0) IntRect(x0, y0, x1 - x0, y1 - y0) else null
}

/** REPLACE returns `shape` itself, not a copy. */
fun combineMasks(base: ByteArray?, shape: ByteArray, op: MaskOp): ByteArray {
    if (op == MaskOp.REPLACE || base == null) return if (op == MaskOp.SUBTRACT) ByteArray(shape.size) else shape
    val out = base.copyOf()
    val value: Byte = if (op == MaskOp.ADD) 1 else 0
    for (i in out.indices) if (shape[i].toInt() != 0) out[i] = value
    return out
}

fun invertMask(mask: ByteArray): ByteArray = ByteArray(mask.size) { if (mask[it].toInt() != 0) 0 else 1 }

fun maskBounds(mask: ByteArray, w: Int, h: Int): IntRect? {
    var x0 = w
    var y0 = h
    var x1 = -1
    var y1 = -1
    for (y in 0 until h) {
        for (x in 0 until w) {
            if (mask[y * w + x].toInt() == 0) continue
            x0 = min(x0, x)
            x1 = max(x1, x)
            y0 = min(y0, y)
            y1 = y
        }
    }
    return if (x1 < 0) null else IntRect(x0, y0, x1 - x0 + 1, y1 - y0 + 1)
}

/**
 * Boundary between selected and unselected pixels as axis-aligned segments
 * [x0, y0, x1, y1, …] in pixel-edge coordinates; collinear neighbours are merged.
 */
fun maskOutline(mask: ByteArray, w: Int, h: Int): IntArray {
    var out = IntArray(256)
    var size = 0
    fun add(x0: Int, y0: Int, x1: Int, y1: Int) {
        if (size + 4 > out.size) out = out.copyOf(out.size * 2)
        out[size++] = x0
        out[size++] = y0
        out[size++] = x1
        out[size++] = y1
    }
    fun at(x: Int, y: Int): Int = if (x >= 0 && y >= 0 && x < w && y < h) mask[y * w + x].toInt() else 0
    // Horizontal edges at y = 0..h, between rows y-1 and y.
    for (y in 0..h) {
        var start = -1
        for (x in 0..w) {
            val edge = x < w && at(x, y - 1) != at(x, y)
            if (edge && start < 0) {
                start = x
            } else if (!edge && start >= 0) {
                add(start, y, x, y)
                start = -1
            }
        }
    }
    // Vertical edges at x = 0..w, between columns x-1 and x.
    for (x in 0..w) {
        var start = -1
        for (y in 0..h) {
            val edge = y < h && at(x - 1, y) != at(x, y)
            if (edge && start < 0) {
                start = y
            } else if (!edge && start >= 0) {
                add(x, start, x, y)
                start = -1
            }
        }
    }
    return out.copyOf(size)
}

/**
 * The segments of a [maskOutline] that touch `area`. Above `limit` only the longest ones stay: a
 * noisy selection has millions of specks, which would take seconds to draw.
 */
fun visibleOutline(outline: IntArray, area: LRect, limit: Int): FloatArray {
    val right = area.x + area.w
    val bottom = area.y + area.h
    fun length(i: Int) = outline[i + 2] - outline[i] + outline[i + 3] - outline[i + 1]
    fun visible(i: Int) = outline[i] <= right && outline[i + 2] >= area.x && outline[i + 1] <= bottom && outline[i + 3] >= area.y
    val longest = 4096
    val counts = IntArray(longest + 1)
    for (i in outline.indices step 4) if (visible(i)) counts[min(longest, length(i))]++
    var shortest = longest
    var kept = counts[longest]
    while (shortest > 1 && kept + counts[shortest - 1] <= limit) kept += counts[--shortest]
    val out = FloatArray(min(limit, kept) * 4)
    var size = 0
    for (i in outline.indices step 4) {
        if (size == out.size) break
        if (length(i) < shortest || !visible(i)) continue
        for (k in 0..3) out[size++] = outline[i + k].toFloat()
    }
    return out
}
