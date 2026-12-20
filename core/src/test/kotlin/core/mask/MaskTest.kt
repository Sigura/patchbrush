package core.mask

import core.IntRect
import core.LRect
import core.Point
import core.image
import core.rows
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class MaskTest {
    private fun floodFill(rgba: ByteArray, w: Int, h: Int, sx: Int, sy: Int, tolerance: Int) =
        floodFill(w, h, sx, sy, tolerance) { a ->
            ByteArray(a.w * a.h * 4) { rgba[((a.y + it / 4 / a.w) * w + a.x + it / 4 % a.w) * 4 + it % 4] }
        }

    @Test
    fun floodFillContinuesAcrossTheStripsItReads() {
        val img = image(3, 600) { x, y -> if (x == 1 && y != 299) intArrayOf(9, 9, 9, 255) else intArrayOf(200, 0, 0, 255) }
        val mask = floodFill(img, 3, 600, 1, 298, 0)
        assertEquals(299, mask.count { it.toInt() == 1 })
        assertEquals(299, mask.sum())
    }

    @Test
    fun floodFillSelectsTheContiguousRegionWithinToleranceOnly() {
        // Left half grey 100 (with one 105 pixel), a black wall in column 2, right half grey 100 again.
        val img = image(5, 3) { x, y ->
            val v = if (x == 2) 0 else if (x == 1 && y == 1) 105 else 100
            intArrayOf(v, v, v, 255)
        }
        assertEquals(listOf("11000", "11000", "11000"), rows(floodFill(img, 5, 3, 0, 0, 8), 5))
        assertEquals(listOf("11000", "10000", "11000"), rows(floodFill(img, 5, 3, 0, 0, 4), 5))
        assertEquals(listOf("00011", "00011", "00011"), rows(floodFill(img, 5, 3, 4, 2, 8), 5))
        assertArrayEquals(ByteArray(15), floodFill(img, 5, 3, 9, 9, 8))
    }

    @Test
    fun floodFillComparesAlphaTooAndHandlesAUShape() {
        val img = image(4, 3) { x, y -> intArrayOf(0, 0, 0, if (y < 2 && (x == 1 || x == 2)) 0 else 255) }
        assertEquals(listOf("1001", "1001", "1111"), rows(floodFill(img, 4, 3, 0, 0, 8), 4))
    }

    @Test
    fun rectMaskClampsAndRounds() {
        assertEquals(listOf("0000", "1100", "1100"), rows(rectMask(4, 3, LRect(-1.0, 1.0, 3.0, 9.0)), 4))
    }

    @Test
    fun polygonMaskFillsPixelsWhoseCentreIsInside() {
        val triangle = listOf(Point(0.0, 0.0), Point(4.0, 0.0), Point(0.0, 4.0))
        assertEquals(listOf("1110", "1100", "1000", "0000"), rows(polygonMask(4, 4, triangle), 4))
        assertEquals(listOf("000", "000"), rows(polygonMask(3, 2, listOf(Point(0.0, 0.0), Point(3.0, 0.0))), 3))
    }

    @Test
    fun combineInvertAndBounds() {
        val a = rectMask(4, 1, LRect(0.0, 0.0, 2.0, 1.0))
        val b = rectMask(4, 1, LRect(1.0, 0.0, 2.0, 1.0))
        assertArrayEquals(byteArrayOf(1, 1, 1, 0), combineMasks(a, b, MaskOp.ADD))
        assertArrayEquals(byteArrayOf(1, 0, 0, 0), combineMasks(a, b, MaskOp.SUBTRACT))
        assertSame(b, combineMasks(a, b, MaskOp.REPLACE))
        assertArrayEquals(ByteArray(4), combineMasks(null, b, MaskOp.SUBTRACT))
        assertArrayEquals(byteArrayOf(0, 0, 1, 1), invertMask(a))
        assertEquals(IntRect(1, 2, 3, 1), maskBounds(rectMask(5, 4, LRect(1.0, 2.0, 3.0, 1.0)), 5, 4))
        assertNull(maskBounds(ByteArray(4), 2, 2))
    }

    @Test
    fun maskOutlineTracesARectangleWithFourMergedSegments() {
        val segments = maskOutline(rectMask(4, 4, LRect(1.0, 1.0, 2.0, 2.0)), 4, 4)
        assertEquals(16, segments.size)
        assertEquals(
            setOf(listOf(1, 1, 3, 1), listOf(1, 3, 3, 3), listOf(1, 1, 1, 3), listOf(3, 1, 3, 3)),
            segments.toList().chunked(4).toSet(),
        )
    }

    @Test
    fun strokeMaskOfASinglePointIsADisc() {
        assertEquals(
            listOf("000000", "001100", "011110", "011110", "001100", "000000"),
            rows(strokeMask(listOf(Point(3.0, 3.0)), 4.0, 6, 6), 6),
        )
    }

    @Test
    fun strokeMaskOfAStraightSegmentHasRoundCaps() {
        assertEquals(
            listOf("0000000000", "0011111100", "0111111110", "0111111110", "0011111100", "0000000000"),
            rows(strokeMask(listOf(Point(3.0, 3.0), Point(7.0, 3.0)), 4.0, 10, 6), 10),
        )
    }

    @Test
    fun strokeMaskOfAPathThatLeavesTheImageIsCutOff() {
        val path = listOf(Point(1.0, 2.0), Point(9.0, 2.0), Point(9.0, -20.0))
        assertEquals(listOf("00000", "11111", "11111", "00000"), rows(strokeMask(path, 2.0, 5, 4), 5))
        assertArrayEquals(ByteArray(20), strokeMask(listOf(Point(-9.0, -9.0)), 4.0, 5, 4))
    }

    @Test
    fun theWidthOfAStrokeFollowsItsShares() {
        val path = listOf(Point(20.0, 30.0), Point(60.0, 30.0), Point(100.0, 30.0))
        val shares = listOf(0.25, 1.0, 0.5)
        val mask = strokeMask(path, 40.0, 130, 60, shares)
        fun height(x: Int) = (0 until 60).count { mask[it * 130 + x].toInt() == 1 }
        assertEquals("narrow start", 10.0, height(20).toDouble(), 2.0)
        assertEquals("halfway", 25.0, height(40).toDouble(), 3.0)
        assertEquals("full", 40.0, height(60).toDouble(), 1.0)
        assertEquals("half", 20.0, height(100).toDouble(), 2.0)
        assertArrayEquals(strokeMask(path, 40.0, 130, 60), strokeMask(path, 40.0, 130, 60, listOf(1.0, 1.0, 1.0)))
        val last = strokeMask(path.take(2), 40.0, 130, 60, shares.take(2))
        assertEquals("the round end is complete", 1, last[30 * 130 + 79].toInt())
        assertEquals(IntRect(0, 10, 80, 40), strokeBounds(path.take(2), 40.0, 130, 60, shares.take(2)))
    }

    @Test
    fun strokeBoundsCoverTheStrokeAndAreClipped() {
        val path = listOf(Point(3.0, 3.0), Point(7.0, 3.0))
        assertEquals(maskBounds(strokeMask(path, 4.0, 10, 6), 10, 6), strokeBounds(path, 4.0, 10, 6))
        assertEquals(IntRect(0, 0, 3, 2), strokeBounds(listOf(Point(1.0, 0.0)), 4.0, 10, 6))
        assertNull(strokeBounds(listOf(Point(-9.0, 3.0)), 4.0, 10, 6))
        assertNull(strokeBounds(emptyList(), 4.0, 10, 6))
    }

    @Test
    fun theVisibleOutlineKeepsTheLongestSegmentsInTheArea() {
        val mask = rectMask(20, 20, LRect(2.0, 2.0, 10.0, 8.0))
        mask[15 * 20 + 15] = 1
        val outline = maskOutline(mask, 20, 20)
        val all = LRect(0.0, 0.0, 20.0, 20.0)
        fun lengths(area: LRect, limit: Int) =
            visibleOutline(outline, area, limit).toList().chunked(4).map { (it[2] - it[0] + it[3] - it[1]).toInt() }.sorted()
        assertEquals(listOf(1, 1, 1, 1, 8, 8, 10, 10), lengths(all, 100))
        assertEquals("the speck goes first", listOf(8, 8, 10, 10), lengths(all, 5))
        assertEquals("only what the window shows", listOf(1, 1, 1, 1), lengths(LRect(14.0, 14.0, 4.0, 4.0), 100))
    }
}
