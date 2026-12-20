package core.document

import core.IntRect
import core.LRect
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TiledSurfaceTest {
    private val limit = SizeLimit(side = 16, pixels = 200)
    private val tiled = TiledSurfaces(ArraySurfaces, limit)

    private fun PixelSurface.all() = read(IntRect(0, 0, width, height))

    /** The same pixels in one surface and in tiles. */
    private fun pair(w: Int, h: Int, seed: Int): Pair<ArraySurface, TiledSurface<ArraySurface>> {
        val random = Random(seed)
        // Opaque, so colours above the alpha do not occur.
        val one = ArraySurface(w, h) { if (it % 4 == 3) 255 else random.nextInt(256) }
        return one to tiled.create(w, h).also { it.write(IntRect(0, 0, w, h), one.data) }
    }

    @Test
    fun tilesCoverTheImageOnceAndStayWithinTheLimit() {
        val areas = tileAreas(50, 33, limit)
        assertTrue(areas.all { limit.allows(it.w, it.h) })
        val hits = IntArray(50 * 33)
        for (a in areas) for (y in a.y until a.y + a.h) for (x in a.x until a.x + a.w) hits[y * 50 + x]++
        assertTrue(hits.all { it == 1 })
    }

    @Test
    fun anImageWithinTheLimitIsOneSurface() =
        assertEquals(listOf(IntRect(0, 0, 16, 12)), tileAreas(16, 12, limit))

    @Test
    fun readsAndWritesAcrossTileBordersLikeOneSurface() {
        val (one, tiles) = pair(50, 33, seed = 1)
        assertTrue(tiles.tiles.size > 1)
        val random = Random(2)
        repeat(300) {
            val x = random.nextInt(50)
            val y = random.nextInt(33)
            val area = IntRect(x, y, 1 + random.nextInt(50 - x), 1 + random.nextInt(33 - y))
            val pixels = random.nextBytes(area.w * area.h * 4)
            one.write(area, pixels)
            tiles.write(area, pixels)
            assertArrayEquals(pixels, tiles.read(area))
        }
        assertArrayEquals(one.data, tiles.all())
    }

    @Test
    fun oneTransparentPixelMakesTheImageTransparent() {
        val (_, tiles) = pair(50, 33, seed = 3)
        assertTrue(tiles.isOpaque)
        tiles.write(IntRect(49, 32, 1, 1), ByteArray(4))
        assertFalse(tiles.isOpaque)
    }

    @Test
    fun aCopyDoesNotChangeWithTheOriginal() {
        val (one, tiles) = pair(50, 33, seed = 4)
        val copy = tiled.copy(tiles)
        tiles.write(IntRect(5, 5, 30, 20), ByteArray(30 * 20 * 4))
        assertArrayEquals(one.data, copy.all())
    }

    @Test
    fun anEditThatRunsOutOfMemoryBetweenTwoTilesChangesNothing() {
        val (one, tiles) = pair(50, 33, seed = 5)
        val history = History(1_000_000)
        tiles.tiles[1].surface.writesUntilFailure = 0
        val edit = PixelEdit(tiles, listOf(PixelChange(IntRect(0, 0, 40, 10), ByteArray(40 * 10 * 4))))
        assertThrows(OutOfMemoryError::class.java) { history.apply(edit) }
        assertArrayEquals(one.data, tiles.all())
        assertFalse(history.canUndo)
    }

    @Test
    fun documentsGiveTheSamePixelsAsOnOneSurface() {
        val (one, tiles) = pair(50, 33, seed = 6)
        val a = EditDocument(one, "", ArraySurfaces, 1_000_000)
        val b = EditDocument(tiles, "", tiled, 1_000_000)
        val (layerA, layerB) = pair(30, 20, seed = 7)
        val place = LRect(7.0, 5.0, 41.0, 26.0)
        fun same(step: String, change: (EditDocument<*>) -> Unit) {
            change(a)
            change(b)
            assertEquals(step, a.width to a.height, b.width to b.height)
            assertArrayEquals(step, a.flatten().all(), b.flatten().all())
        }
        val edit = PixelChange(IntRect(10, 8, 20, 18), Random(8).nextBytes(20 * 18 * 4).also { for (i in 3 until it.size step 4) it[i] = -1 })
        same("edit") { it.edit(listOf(edit)) }
        a.addLayer("layer", layerA, place)
        b.addLayer("layer", layerB, place)
        same("scaled layer") {}
        same("crop") { it.crop(IntRect(3, 4, 40, 25)) }
        Turn.entries.forEach { turn -> same("$turn") { it.turn(turn) } }
        same("merge") { it.mergeDown(1) }
        assertTrue(b.active.surface.tiles.size > 1)
        repeat(8) { i -> same("undo $i") { it.undo() } }
        assertFalse(b.canUndo)
        assertArrayEquals(one.data, b.flatten().all())
    }
}
