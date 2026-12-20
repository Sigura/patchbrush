package core.document

import core.IntRect
import core.intersect
import kotlin.math.min
import kotlin.math.sqrt

private const val TILE_SIDE = 2048

/**
 * One image made of surfaces side by side, for images larger than one surface can be. `tiles` cover
 * it without overlapping. A write that fails can leave some tiles written.
 */
class TiledSurface<S : PixelSurface>(override val width: Int, override val height: Int, val tiles: List<Tile<S>>) : PixelSurface {
    class Tile<S>(val area: IntRect, val surface: S)

    constructor(surface: S) : this(surface.width, surface.height, listOf(Tile(IntRect(0, 0, surface.width, surface.height), surface)))

    override val isOpaque: Boolean get() = tiles.all { it.surface.isOpaque }

    override fun read(area: IntRect): ByteArray {
        val out by lazy(LazyThreadSafetyMode.NONE) { ByteArray(area.w * area.h * 4) }
        forParts(area) { tile, part, inTile ->
            val pixels = tile.surface.read(inTile)
            if (part == area) return pixels
            copyRows(pixels, IntRect(0, 0, part.w, part.h), part.w, out, part.x - area.x, part.y - area.y, area.w)
        }
        return out
    }

    override fun write(area: IntRect, pixels: ByteArray) = forParts(area) { tile, part, inTile ->
        if (part == area) return tile.surface.write(inTile, pixels)
        val own = ByteArray(part.w * part.h * 4)
        copyRows(pixels, IntRect(part.x - area.x, part.y - area.y, part.w, part.h), area.w, own, 0, 0, part.w)
        tile.surface.write(inTile, own)
    }

    /** `part` is in pixels of the image, `inTile` the same part in pixels of the tile. */
    private inline fun forParts(area: IntRect, action: (tile: Tile<S>, part: IntRect, inTile: IntRect) -> Unit) {
        for (tile in tiles) {
            val part = intersect(tile.area, area) ?: continue
            action(tile, part, part.copy(x = part.x - tile.area.x, y = part.y - tile.area.y))
        }
    }
}

private fun copyRows(from: ByteArray, part: IntRect, fromWidth: Int, to: ByteArray, x: Int, y: Int, toWidth: Int) {
    for (row in 0 until part.h) {
        val start = ((part.y + row) * fromWidth + part.x) * 4
        from.copyInto(to, ((y + row) * toWidth + x) * 4, start, start + part.w * 4)
    }
}

/** Uses one surface where `limit` allows it and tiles otherwise. `limit` is for one surface. */
class TiledSurfaces<S : PixelSurface>(
    private val surfaces: SurfaceFactory<S>,
    private val limit: SizeLimit,
) : SurfaceFactory<TiledSurface<S>> {
    override fun create(width: Int, height: Int, opaque: Boolean) =
        TiledSurface(width, height, tileAreas(width, height, limit).map { TiledSurface.Tile(it, surfaces.create(it.w, it.h, opaque)) })

    override fun copy(surface: TiledSurface<S>) =
        TiledSurface(surface.width, surface.height, surface.tiles.map { TiledSurface.Tile(it.area, surfaces.copy(it.surface)) })
}

/** How a w×h image is split, row by row. */
fun tileAreas(w: Int, h: Int, limit: SizeLimit): List<IntRect> {
    if (limit.allows(w, h)) return listOf(IntRect(0, 0, w, h))
    val side = minOf(TILE_SIDE, limit.side, sqrt(limit.pixels.toDouble()).toInt())
    return (0 until h step side).flatMap { y ->
        (0 until w step side).map { x -> IntRect(x, y, min(side, w - x), min(side, h - y)) }
    }
}
