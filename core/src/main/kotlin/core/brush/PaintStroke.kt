package core.brush

import core.IntRect
import core.document.PixelChange
import core.document.PixelSurface
import core.intersect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The outline of a tip. FLAT is a chisel: an ellipse a quarter as wide as long, from lower left to upper right. */
enum class TipShape { ROUND, SQUARE, FLAT }

/**
 * A brush tip. Shares run from 0 to 1, `spacing` is a share of the diameter. `diameter` and `flow`
 * are those at full pressure.
 */
class Tip(
    private val diameter: Double,
    private val hardness: Double,
    private val spacing: Double,
    val flow: Double,
    val opacity: Double,
    private val pressureSize: Boolean = false,
    private val pressureFlow: Boolean = false,
    private val shape: TipShape = TipShape.ROUND,
) {
    val followsPressure = pressureSize || pressureFlow

    /** Whether a dab would come out stronger or larger if the pen were pressed harder. */
    fun canGrow(pressure: Double) = pressure < 1 && followsPressure

    private fun size(pressure: Double) = if (pressureSize) diameter * pressure else diameter

    /** Distance from a dab to the next one. */
    fun step(pressure: Double) = max(0.5, spacing * size(pressure))

    fun at(pressure: Double) = Print(max(0.5, size(pressure) / 2), hardness, if (pressureFlow) pressure else 1.0, shape)
}

/** What the tip leaves at one pressure; `most` is its strength in the middle. */
class Print(radius: Double, hardness: Double, private val most: Double, private val shape: TipShape = TipShape.ROUND) {
    /** Half a pixel more than the radius, so hard edges are smooth and the smallest brush hits a pixel. */
    val reach = radius + 0.5
    private val fade = max(1.0, (1 - hardness) * radius + 0.5)

    /** How strongly a dab covers a point this far from its centre. */
    fun strength(dx: Double, dy: Double): Double {
        val distance = when (shape) {
            TipShape.ROUND -> sqrt(dx * dx + dy * dy)
            TipShape.SQUARE -> max(abs(dx), abs(dy))
            TipShape.FLAT -> {
                val along = (dx - dy) * HALF_SQRT2
                val across = (dx + dy) * HALF_SQRT2 * FLAT_RATIO
                sqrt(along * along + across * across)
            }
        }
        return if (distance >= reach) 0.0 else most * min(1.0, (reach - distance) / fade)
    }

    private companion object {
        const val HALF_SQRT2 = 0.7071067811865476
        const val FLAT_RATIO = 4.0
    }
}

/** Limits a stroke to a selection: `mask` has rows of `width`, its corner lies at (`left`, `top`) of the surface. */
class Clip(private val mask: ByteArray, private val width: Int, private val left: Int, private val top: Int) {
    private val height = mask.size / width

    fun contains(x: Int, y: Int): Boolean {
        val mx = x - left
        val my = y - top
        return mx in 0 until width && my in 0 until height && mask[my * width + mx].toInt() != 0
    }
}

/**
 * A brush stroke in pixels of `surface`, which it changes while it is drawn. Work and memory are
 * split into tiles, because a copy of a whole photo may not fit on the heap. `T` is what a kind of
 * stroke keeps for each tile.
 */
abstract class PaintStroke<T : Any>(private val surface: PixelSurface, protected val tip: Tip, private val clip: Clip?) {
    protected class Tile<T>(val area: IntRect, val before: ByteArray) {
        var state: T? = null
        var pending: IntRect? = null
        var changed: IntRect? = null
    }

    private val tiles = HashMap<Int, Tile<T>>()
    private val columns = (surface.width + TILE - 1) / TILE
    private val spacer = DabSpacer(tip::step)

    /** The first dab of a pen, until the pen moves on or is lifted: it lands lightly, and a dot gets the pressure that follows. */
    private var landing: DabPoint? = null
    private var peak = 0.0

    /** The surface as it was before the stroke. */
    protected val untouched = object : PixelSurface {
        override val width = surface.width
        override val height = surface.height
        override fun read(area: IntRect) = gather(area) { it.before }
        override fun write(area: IntRect, pixels: ByteArray) = throw UnsupportedOperationException()
    }

    protected abstract fun newState(tile: Tile<T>): T

    /** Runs before a dab changes any tile. `area` is what the dab covers. */
    protected open fun prepare(dab: DabPoint, area: IntRect) = Unit

    /** Adds the dab at pixel `i` of the tile, which is (x, y) of the surface. */
    protected abstract fun paint(state: T, i: Int, x: Int, y: Int, strength: Double)

    /** Writes the result for pixel `i` of the tile to `out` at `o`. */
    protected abstract fun result(tile: Tile<T>, state: T, i: Int, out: ByteArray, o: Int)

    /** Draws on through these points and returns the area that changed. */
    fun draw(points: List<DabPoint>): IntRect? {
        for (p in points) {
            val last = spacer.lastPoint
            val isFirst = last == null
            if (last != null && p.x == last.x && p.y == last.y && (landing != null || !tip.followsPressure)) {
                peak = max(peak, p.pressure)
                continue
            }
            val dabs = spacer.to(p)
            if (isFirst && tip.canGrow(p.pressure)) {
                landing = p
                peak = p.pressure
                continue
            }
            peak = max(peak, p.pressure)
            if (dabs.isEmpty()) continue
            landing?.let(::place)
            landing = null
            dabs.forEach(::place)
        }
        return flush()
    }

    /** Draws what still waits when the pointer is lifted, and returns the area that changed. */
    fun finish(): IntRect? {
        landing?.let { place(it.copy(pressure = peak)) }
        landing = null
        return flush()
    }

    private fun flush(): IntRect? {
        var all: IntRect? = null
        for (tile in tiles.values) {
            val part = tile.pending ?: continue
            tile.pending = null
            surface.write(part, render(tile, part))
            tile.changed = union(tile.changed, part)
            all = union(all, part)
        }
        return all
    }

    /** What the stroke has overwritten, for the history. */
    fun replaced(): List<PixelChange> = tiles.values.mapNotNull { tile ->
        tile.changed?.let { PixelChange(it, crop(tile, tile.before, it)) }
    }

    fun revert() = replaced().forEach { surface.write(it.area, it.pixels) }

    private fun place(dab: DabPoint) {
        val print = tip.at(dab.pressure)
        val area = intersect(
            IntRect(
                floor(dab.x - print.reach).toInt(), floor(dab.y - print.reach).toInt(),
                ceil(2 * print.reach).toInt() + 1, ceil(2 * print.reach).toInt() + 1,
            ),
            IntRect(0, 0, surface.width, surface.height),
        ) ?: return
        prepare(dab, area)
        eachTile(area) { tile, part ->
            val state = tile.state ?: newState(tile).also { tile.state = it }
            for (y in part.y until part.y + part.h) {
                val dy = y + 0.5 - dab.y
                for (x in part.x until part.x + part.w) {
                    val dx = x + 0.5 - dab.x
                    val strength = print.strength(dx, dy)
                    if (strength > 0 && clip?.contains(x, y) != false) {
                        paint(state, (y - tile.area.y) * tile.area.w + x - tile.area.x, x, y, strength)
                    }
                }
            }
            tile.pending = union(tile.pending, part)
        }
    }

    private fun render(tile: Tile<T>, part: IntRect): ByteArray {
        val out = crop(tile, tile.before, part)
        val state = tile.state ?: return out
        var o = 0
        for (y in part.y until part.y + part.h) {
            var i = (y - tile.area.y) * tile.area.w + part.x - tile.area.x
            repeat(part.w) {
                result(tile, state, i++, out, o)
                o += 4
            }
        }
        return out
    }

    /** Pixels of an area that may reach beyond the surface, where they are transparent. */
    protected fun gather(area: IntRect, pixels: (Tile<T>) -> ByteArray): ByteArray {
        val out = ByteArray(area.w * area.h * 4)
        val inside = intersect(area, IntRect(0, 0, surface.width, surface.height)) ?: return out
        eachTile(inside) { tile, part ->
            val from = pixels(tile)
            for (y in part.y until part.y + part.h) {
                val i = ((y - tile.area.y) * tile.area.w + part.x - tile.area.x) * 4
                from.copyInto(out, ((y - area.y) * area.w + part.x - area.x) * 4, i, i + part.w * 4)
            }
        }
        return out
    }

    private inline fun eachTile(area: IntRect, use: (Tile<T>, IntRect) -> Unit) {
        for (ty in area.y / TILE..(area.y + area.h - 1) / TILE) for (tx in area.x / TILE..(area.x + area.w - 1) / TILE) {
            val tile = tiles.getOrPut(ty * columns + tx) {
                val x = tx * TILE
                val y = ty * TILE
                val covered = IntRect(x, y, min(TILE, surface.width - x), min(TILE, surface.height - y))
                Tile(covered, surface.read(covered))
            }
            intersect(tile.area, area)?.let { use(tile, it) }
        }
    }

    private fun crop(tile: Tile<T>, pixels: ByteArray, part: IntRect): ByteArray {
        if (part == tile.area) return pixels.copyOf()
        val out = ByteArray(part.w * part.h * 4)
        for (y in 0 until part.h) {
            val i = ((part.y + y - tile.area.y) * tile.area.w + part.x - tile.area.x) * 4
            pixels.copyInto(out, y * part.w * 4, i, i + part.w * 4)
        }
        return out
    }

    private companion object {
        const val TILE = 256
    }
}

private fun union(a: IntRect?, b: IntRect): IntRect {
    if (a == null) return b
    val x = min(a.x, b.x)
    val y = min(a.y, b.y)
    return IntRect(x, y, max(a.x + a.w, b.x + b.w) - x, max(a.y + a.h, b.y + b.h) - y)
}
