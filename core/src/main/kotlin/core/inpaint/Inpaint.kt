package core.inpaint

import core.IntRect
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** `patchRadius` r gives patches of (2r+1)² pixels. */
data class InpaintOptions(val patchRadius: Int = 3, val seed: Int = 1)

class NotEnoughSurroundingsException :
    Exception("Not enough surrounding pixels to fill the selection from")

private const val MAX_THREADS = 8

const val DEFAULT_MARGIN_FACTOR = 0.75

/** RGBA as floats; `hole` is 1 where the pixel has to be rebuilt. */
private class Level(val w: Int, val h: Int, val img: FloatArray, val hole: ByteArray)

private class Mulberry32(var state: Int) {
    fun next(): Double {
        state += STEP
        return output(state)
    }

    companion object {
        /** The state grows by this much per number, so the state after n numbers is `state + n * STEP`. */
        const val STEP = 0x6d2b79f5

        fun output(state: Int): Double {
            var t = state
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            return (t xor (t ushr 14)).toUInt().toDouble() / 4294967296.0
        }
    }
}

/** Summed-area table of the hole mask, (w+1)×(h+1). */
private fun holeIntegral(l: Level): IntArray {
    val w = l.w
    val s = IntArray((w + 1) * (l.h + 1))
    for (y in 0 until l.h) {
        var row = 0
        for (x in 0 until w) {
            row += l.hole[y * w + x]
            s[(y + 1) * (w + 1) + x + 1] = s[y * (w + 1) + x + 1] + row
        }
    }
    return s
}

private fun holesIn(s: IntArray, w: Int, x0: Int, y0: Int, x1: Int, y1: Int): Int {
    val stride = w + 1
    return s[y1 * stride + x1] - s[y0 * stride + x1] - s[y1 * stride + x0] + s[y0 * stride + x0]
}

private fun holeExtent(l: Level): Int {
    var x0 = l.w
    var y0 = l.h
    var x1 = -1
    var y1 = -1
    for (i in l.hole.indices) {
        if (l.hole[i].toInt() == 0) continue
        val x = i % l.w
        val y = i / l.w
        x0 = min(x0, x)
        x1 = max(x1, x)
        y0 = min(y0, y)
        y1 = max(y1, y)
    }
    return if (x1 < 0) 0 else max(x1 - x0, y1 - y0) + 1
}

private fun downsample(l: Level): Level {
    val w = (l.w + 1) / 2
    val h = (l.h + 1) / 2
    val img = FloatArray(w * h * 4)
    val hole = ByteArray(w * h)
    val acc = DoubleArray(4)
    for (y in 0 until h) {
        for (x in 0 until w) {
            var n = 0
            var anyHole = 0
            acc.fill(0.0)
            for (dy in 0 until 2) {
                for (dx in 0 until 2) {
                    val fx = 2 * x + dx
                    val fy = 2 * y + dy
                    if (fx >= l.w || fy >= l.h) continue
                    val i = fy * l.w + fx
                    if (l.hole[i].toInt() != 0) {
                        anyHole = 1
                        continue
                    }
                    for (c in 0 until 4) acc[c] += l.img[i * 4 + c].toDouble()
                    n++
                }
            }
            val o = y * w + x
            // Conservative: a coarse pixel touching the hole is hole, so coarse sources are clean.
            hole[o] = anyHole.toByte()
            if (n > 0) for (c in 0 until 4) img[o * 4 + c] = (acc[c] / n).toFloat()
        }
    }
    return Level(w, h, img, hole)
}

/** Fills hole pixels layer by layer from the average of their known 8-neighbours. */
private fun diffuseFill(l: Level) {
    val w = l.w
    val h = l.h
    val img = l.img
    val known = BooleanArray(w * h) { l.hole[it].toInt() == 0 }
    var remaining = known.count { !it }
    val acc = DoubleArray(4)
    val ring = IntArray(remaining)
    while (remaining > 0) {
        var ringSize = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (known[i]) continue
                acc.fill(0.0)
                var n = 0
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) {
                    for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                        if (!known[ny * w + nx]) continue
                        for (c in 0 until 4) acc[c] += img[(ny * w + nx) * 4 + c].toDouble()
                        n++
                    }
                }
                if (n > 0) {
                    for (c in 0 until 4) img[i * 4 + c] = (acc[c] / n).toFloat()
                    ring[ringSize++] = i
                }
            }
        }
        if (ringSize == 0) throw NotEnoughSurroundingsException()
        for (k in 0 until ringSize) known[ring[k]] = true
        remaining -= ringSize
    }
}

private class Solver(
    val l: Level,
    private val r: Int,
    private val rand: Mulberry32,
    private val workers: Workers,
) {
    private val w = l.w
    private val h = l.h
    private val patchPixels = (2 * r + 1) * (2 * r + 1)

    /** Centres of patches that lie inside the image and hold no hole pixel. */
    val valid = BooleanArray(w * h)
    val validList: IntArray

    /** Pixels whose patch touches the hole, row-major. */
    val targets: IntArray

    /** Source centre per pixel (-1 where the pixel is not a target). */
    val nnf = IntArray(w * h) { -1 }
    private val dist = DoubleArray(w * h)
    private val weight = DoubleArray(w * h)

    /** Index in `targets` of the first target of each row; the last entry is the target count. */
    private val rowStart = IntArray(h + 1)

    init {
        val s = holeIntegral(l)
        val sources = IntArray(w * h)
        val found = IntArray(w * h)
        var sourceCount = 0
        var targetCount = 0
        for (y in 0 until h) {
            rowStart[y] = targetCount
            for (x in 0 until w) {
                val i = y * w + x
                val inside = x >= r && y >= r && x < w - r && y < h - r
                if (inside && holesIn(s, w, x - r, y - r, x + r + 1, y + r + 1) == 0) {
                    valid[i] = true
                    sources[sourceCount++] = i
                }
                if (holesIn(s, w, max(0, x - r), max(0, y - r), min(w, x + r + 1), min(h, y + r + 1)) != 0) {
                    found[targetCount++] = i
                }
            }
        }
        rowStart[h] = targetCount
        validList = sources.copyOf(sourceCount)
        targets = found.copyOf(targetCount)
    }

    private fun randomSource(): Int = validList[(rand.next() * validList.size).toInt()]

    fun randomInit() {
        for (t in targets) nnf[t] = randomSource()
    }

    /** NNF from the coarser level's solution: same relative position, doubled. */
    fun upsampleFrom(c: Solver) {
        val cw = c.w
        for (t in targets) {
            val x = t % w
            val y = t / w
            val cs = c.nnf[min(c.h - 1, y shr 1) * cw + min(cw - 1, x shr 1)]
            var s = -1
            if (cs >= 0) {
                val sx = 2 * (cs % cw) + (x and 1)
                val sy = 2 * (cs / cw) + (y and 1)
                if (sx < w && sy < h && valid[sy * w + sx]) s = sy * w + sx
            }
            nnf[t] = if (s >= 0) s else randomSource()
        }
    }

    /** Sum of squared differences over the patch (target pixels outside the image are skipped). */
    private fun patchDist(t: Int, s: Int, cutoff: Double): Double {
        val img = l.img
        val ty = t / w
        val tx = t - ty * w
        val left = max(-r, -tx)
        val count = min(r, w - 1 - tx) - left + 1
        val toSource = (s - t) * 4
        var d = 0.0
        for (dy in max(-r, -ty)..min(r, h - 1 - ty)) {
            var a = (t + dy * w + left) * 4
            val end = a + count * 4
            while (a < end) {
                val b = a + toSource
                val d0 = img[a].toDouble() - img[b].toDouble()
                val d1 = img[a + 1].toDouble() - img[b + 1].toDouble()
                val d2 = img[a + 2].toDouble() - img[b + 2].toDouble()
                val d3 = img[a + 3].toDouble() - img[b + 3].toDouble()
                d += d0 * d0 + d1 * d1 + d2 * d2 + d3 * d3
                a += 4
            }
            if (d >= cutoff) return d
        }
        return d
    }

    private fun tryCandidate(t: Int, s: Int) {
        if (s < 0 || s >= valid.size || !valid[s] || s == nnf[t]) return
        val d = patchDist(t, s, dist[t])
        if (d < dist[t]) {
            dist[t] = d
            nnf[t] = s
        }
    }

    fun patchMatch(passes: Int, isCancelled: () -> Boolean) {
        refreshDistances()
        for (pass in 0 until passes) {
            if (isCancelled()) throw CancellationException("Inpainting was cancelled")
            runPass(forward = pass % 2 == 0)
        }
    }

    /**
     * One scan over the targets. A target reads only the results of its previous neighbour in the
     * row and in the previous row, so rows run in parallel, each staying behind the row before it.
     * Every target starts from the random state it would have in a sequential scan. The result is
     * therefore the same for any number of threads.
     */
    private fun runPass(forward: Boolean) {
        val n = targets.size
        val dir = if (forward) -1 else 1
        val drawsPerTarget = 2 * (32 - max(w, h).countLeadingZeroBits())
        val stepPerTarget = drawsPerTarget * Mulberry32.STEP
        val startState = rand.state
        // Columns finished per row, counted in scan direction.
        val finished = AtomicIntegerArray(h)
        for (y in 0 until h) if (rowStart[y] == rowStart[y + 1]) finished.set(y, w)

        workers.forEachRow(h, n) { index ->
            val y = if (forward) index else h - 1 - index
            val first = rowStart[y]
            val count = rowStart[y + 1] - first
            val previous = y + dir
            var ready = if (previous in 0 until h) 0 else w
            for (j in 0 until count) {
                val k = if (forward) first + j else first + count - 1 - j
                val t = targets[k]
                val x = t - y * w
                val column = if (forward) x else w - 1 - x
                if (column >= ready) ready = workers.awaitAbove(finished, previous, column)
                searchTarget(t, x, y, dir, startState + (if (forward) k else n - 1 - k) * stepPerTarget)
                if (j % 32 == 31) finished.set(y, column + 1)
            }
            finished.set(y, w)
        }
        rand.state = startState + n * stepPerTarget
    }

    private fun searchTarget(t: Int, x: Int, y: Int, dir: Int, startState: Int) {
        // Propagation: a neighbour's match, shifted back by the same step.
        if (x + dir in 0 until w) {
            val ns = nnf[t + dir]
            if (ns >= 0 && ns % w - dir in 0 until w) tryCandidate(t, ns - dir)
        }
        if (y + dir in 0 until h) {
            val ns = nnf[t + dir * w]
            if (ns >= 0) tryCandidate(t, ns - dir * w)
        }
        // Random search in shrinking windows around the current best.
        var state = startState
        var reach = max(w, h)
        while (reach >= 1) {
            val s = nnf[t]
            val row = s / w
            state += Mulberry32.STEP
            val sx = s - row * w + ((Mulberry32.output(state) * 2 - 1) * reach).roundToInt()
            state += Mulberry32.STEP
            val sy = row + ((Mulberry32.output(state) * 2 - 1) * reach).roundToInt()
            if (sx >= 0 && sy >= 0 && sx < w && sy < h) tryCandidate(t, sy * w + sx)
            reach /= 2
        }
    }

    /**
     * Each hole pixel becomes the similarity-weighted average of what the overlapping patches
     * propose. Patches are read in row-major order, which fixes the rounding of the sums. Sources
     * hold no hole pixels, so writing in place does not disturb other rows.
     */
    fun vote() {
        val img = l.img
        val hole = l.hole
        var mean = 0.0
        for (t in targets) mean += dist[t] / patchPixels
        mean = mean / max(1, targets.size) + 1e-6
        workers.forEachRow(h, targets.size) { y ->
            for (k in rowStart[y] until rowStart[y + 1]) {
                val t = targets[k]
                // StrictMath uses the same fdlibm algorithm as V8, so weights match the web editor.
                weight[t] = StrictMath.exp(-dist[t] / patchPixels / (2 * mean))
            }
        }
        workers.forEachRow(h, targets.size) { y ->
            for (k in rowStart[y] until rowStart[y + 1]) {
                val q = targets[k]
                if (hole[q].toInt() == 0) continue
                val x = q - y * w
                var c0 = 0.0
                var c1 = 0.0
                var c2 = 0.0
                var c3 = 0.0
                var sum = 0.0
                for (ty in max(0, y - r)..min(h - 1, y + r)) {
                    for (t in ty * w + max(0, x - r)..ty * w + min(w - 1, x + r)) {
                        val wt = weight[t]
                        val b = (nnf[t] + q - t) * 4
                        c0 += wt * img[b]
                        c1 += wt * img[b + 1]
                        c2 += wt * img[b + 2]
                        c3 += wt * img[b + 3]
                        sum += wt
                    }
                }
                if (sum == 0.0) continue
                img[q * 4] = (c0 / sum).toFloat()
                img[q * 4 + 1] = (c1 / sum).toFloat()
                img[q * 4 + 2] = (c2 / sum).toFloat()
                img[q * 4 + 3] = (c3 / sum).toFloat()
            }
        }
    }

    /** Votes need distances: computes them for the current NNF and image. */
    fun refreshDistances() = workers.forEachRow(h, targets.size) { y ->
        for (k in rowStart[y] until rowStart[y + 1]) {
            val t = targets[k]
            dist[t] = patchDist(t, nnf[t], Double.POSITIVE_INFINITY)
        }
    }
}

/**
 * Returns a copy of `rgba` (w×h, 4 bytes per pixel) with the pixels where `hole` is non-zero
 * rebuilt from patches of the rest of the image: multi-scale PatchMatch with patch voting, after
 * Wexler et al. 2007, coarse to fine.
 *
 * `progress` gets the finished share (0 to 1) after each pyramid level. `isCancelled` is polled
 * once per PatchMatch pass.
 *
 * @throws NotEnoughSurroundingsException when no whole patch lies outside the hole
 * @throws CancellationException when `isCancelled` returns true
 */
fun inpaint(
    rgba: ByteArray,
    w: Int,
    h: Int,
    hole: ByteArray,
    opts: InpaintOptions = InpaintOptions(),
    progress: (Float) -> Unit = {},
    isCancelled: () -> Boolean = { false },
): ByteArray = Workers(min(MAX_THREADS, Runtime.getRuntime().availableProcessors())).use {
    inpaint(rgba, w, h, hole, opts, it, progress, isCancelled)
}

internal fun inpaint(
    rgba: ByteArray,
    w: Int,
    h: Int,
    hole: ByteArray,
    opts: InpaintOptions,
    workers: Workers,
    progress: (Float) -> Unit = {},
    isCancelled: () -> Boolean = { false },
): ByteArray {
    require(rgba.size == w * h * 4 && hole.size == w * h) { "Buffer sizes do not match ${w}x$h" }
    val r = opts.patchRadius
    val rand = Mulberry32(opts.seed)
    val out = rgba.copyOf()
    if (hole.all { it.toInt() == 0 }) return out
    val base = Level(
        w,
        h,
        FloatArray(rgba.size) { (rgba[it].toInt() and 0xff).toFloat() },
        ByteArray(hole.size) { if (hole[it].toInt() != 0) 1 else 0 },
    )
    val levels = mutableListOf(base)
    while (true) {
        val l = levels.last()
        // Stop once the hole is about patch-sized or the image too small for useful patches.
        if (min(l.w, l.h) < 4 * (2 * r + 1) || holeExtent(l) <= 2 * r + 1) break
        val next = downsample(l)
        if (Solver(next, r, rand, workers).validList.isEmpty()) break
        levels.add(next)
    }

    var prev: Solver? = null
    for (i in levels.indices.reversed()) {
        val s = Solver(levels[i], r, rand, workers)
        if (s.validList.isEmpty()) throw NotEnoughSurroundingsException()
        if (prev != null) {
            s.upsampleFrom(prev)
            s.refreshDistances()
            s.vote()
        } else {
            diffuseFill(levels[i])
            s.randomInit()
        }
        repeat(if (i == 0) 2 else 4) {
            s.patchMatch(2, isCancelled)
            s.vote()
        }
        prev = s
        progress((levels.size - i).toFloat() / levels.size)
    }
    for (q in 0 until w * h) {
        if (base.hole[q].toInt() == 0) continue
        for (c in 0 until 4) out[q * 4 + c] = base.img[q * 4 + c].toDouble().roundToInt().coerceIn(0, 255).toByte()
    }
    return out
}

/**
 * Area worth giving the solver: the hole bounds plus a margin, clamped to w×h. The margin is
 * `marginFactor` times the longer side of the hole, and at least `minMargin`.
 */
fun contextRect(hole: IntRect, w: Int, h: Int, minMargin: Int = 24, marginFactor: Double = DEFAULT_MARGIN_FACTOR): IntRect {
    val m = max(minMargin, (max(hole.w, hole.h) * marginFactor).roundToInt())
    val x0 = max(0, hole.x - m)
    val y0 = max(0, hole.y - m)
    val x1 = min(w, hole.x + hole.w + m)
    val y1 = min(h, hole.y + hole.h + m)
    return IntRect(x0, y0, x1 - x0, y1 - y0)
}
