package core.inpaint

import core.IntRect
import core.LRect
import core.Point
import core.image
import core.mask.maskBounds
import core.mask.rectMask
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

class InpaintTest {
    private fun holeRect(w: Int, h: Int, x0: Int, y0: Int, x1: Int, y1: Int) =
        ByteArray(w * h) { if (it % w in x0 until x1 && it / w in y0 until y1) 1 else 0 }

    @Test
    fun fillsAHoleInAFlatImageAndLeavesOtherPixelsAlone() {
        val w = 40
        val h = 30
        val hole = holeRect(w, h, 15, 10, 25, 20)
        val img = image(w, h) { x, y -> if (hole[y * w + x] == 1.toByte()) intArrayOf(255, 0, 0, 255) else intArrayOf(30, 120, 200, 255) }
        assertArrayEquals(image(w, h) { _, _ -> intArrayOf(30, 120, 200, 255) }, inpaint(img, w, h, hole))
    }

    @Test
    fun continuesVerticalStripesThroughTheHole() {
        val w = 64
        val h = 48
        fun stripe(x: Int) = if (x / 4 % 2 == 1) 255 else 0
        val hole = holeRect(w, h, 24, 16, 40, 32)
        val img = image(w, h) { x, y ->
            if (hole[y * w + x] == 1.toByte()) intArrayOf(128, 0, 128, 255) else intArrayOf(stripe(x), stripe(x), stripe(x), 255)
        }
        val out = inpaint(img, w, h, hole, InpaintOptions(seed = 7))
        val wrong = hole.indices.count { hole[it] == 1.toByte() && abs((out[it * 4].toInt() and 0xff) - stripe(it % w)) > 64 }
        assertTrue("$wrong of 256 hole pixels off the stripe pattern", wrong <= 25)
    }

    @Test
    fun withoutAHoleReturnsAnEqualCopyAndWithNoSourcePatchesThrows() {
        val img = image(8, 8) { _, _ -> intArrayOf(1, 2, 3, 4) }
        val same = inpaint(img, 8, 8, ByteArray(64))
        assertNotSame(img, same)
        assertArrayEquals(img, same)
        assertThrows(NotEnoughSurroundingsException::class.java) { inpaint(img, 8, 8, ByteArray(64) { 1 }) }
    }

    @Test
    fun contextRectAddsAMarginAndClamps() {
        assertEquals(IntRect(20, 20, 70, 80), contextRect(IntRect(50, 50, 10, 40), 200, 100))
        assertEquals(IntRect(0, 0, 10, 10), contextRect(IntRect(0, 0, 4, 4), 10, 10, 24))
    }

    @Test
    fun marginFactorScalesTheSearchArea() {
        val hole = IntRect(200, 200, 100, 40)
        assertEquals(IntRect(150, 150, 200, 140), contextRect(hole, 600, 600, marginFactor = 0.5))
        assertEquals(IntRect(125, 125, 250, 190), contextRect(hole, 600, 600, marginFactor = 0.75))
        assertEquals(IntRect(50, 50, 400, 340), contextRect(hole, 600, 600, marginFactor = 1.5))
    }

    @Test
    fun nearStrokesShareARegionAndDistantOnesDoNot() {
        fun dot(x: Double, y: Double) = Stroke(listOf(Point(x, y)), 20.0)
        val near = strokeRegions(listOf(dot(100.0, 100.0), dot(140.0, 100.0)), 1000, 800)
        assertEquals(listOf(contextRect(IntRect(90, 90, 60, 20), 1000, 800)), near.map { it.area })
        assertEquals(IntRect(45, 45, 60, 20), maskBounds(near[0].hole, near[0].area.w, near[0].area.h))

        val far = strokeRegions(listOf(dot(100.0, 100.0), dot(900.0, 700.0)), 1000, 800)
        assertEquals(listOf(IntRect(66, 66, 68, 68), IntRect(866, 666, 68, 68)), far.map { it.area })
        assertEquals(emptyList<FillRegion>(), strokeRegions(listOf(dot(-50.0, 100.0)), 1000, 800))
    }

    @Test
    fun maskRegionCutsTheHoleOutOfTheSelection() {
        val region = maskRegion(rectMask(200, 100, LRect(50.0, 50.0, 10.0, 40.0)), 200, 100)!!
        assertEquals(IntRect(20, 20, 70, 80), region.area)
        assertEquals(IntRect(30, 30, 10, 40), maskBounds(region.hole, 70, 80))
        assertEquals(400, region.hole.count { it.toInt() == 1 })
        assertNull(maskRegion(ByteArray(20), 5, 4))
    }

    @Test
    fun reportsProgressPerLevelAndPollsCancellationPerPass() {
        val w = 64
        val h = 64
        val hole = holeRect(w, h, 26, 26, 38, 38)
        val img = image(w, h) { x, y -> intArrayOf(x * 4, y * 4, 0, 255) }
        val steps = mutableListOf<Float>()
        var polls = 0
        inpaint(img, w, h, hole, progress = { steps.add(it) }, isCancelled = { polls++; false })
        assertEquals(listOf(0.5f, 1f), steps)
        assertEquals("4 rounds on the coarse level and 2 at full size, 2 passes each", 12, polls)

        polls = 0
        assertThrows(CancellationException::class.java) { inpaint(img, w, h, hole, isCancelled = { ++polls == 3 }) }
        assertEquals(3, polls)
    }

    @Test
    fun threadCountDoesNotChangeTheResult() {
        val w = 300
        val h = 260
        val hole = ByteArray(w * h) { if ((it % w - 150) * (it % w - 150) + (it / w - 130) * (it / w - 130) < 70 * 70) 1 else 0 }
        val img = image(w, h) { x, y -> intArrayOf(x * y / 7 and 255, x * 5 + y and 255, (x xor y) and 255, 255) }
        val single = Workers(1).use { inpaint(img, w, h, hole, InpaintOptions(), it) }
        for (threads in listOf(2, 8, 32)) {
            assertArrayEquals("$threads threads", single, Workers(threads).use { inpaint(img, w, h, hole, InpaintOptions(), it) })
        }
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun aGentleFillMixesOnlyTheHoleAndRepeatedFillsComeClose() {
        val before = bytes(0, 0, 0, -1, 100, 100, 100, -1)
        val filled = bytes(50, 50, 50, -1, 200, 0, 250, -1)
        val hole = bytes(0, 1)
        assertArrayEquals(bytes(0, 0, 0, -1, 140, 60, 160, -1), blendFill(before, filled, hole, 0.4))
        assertArrayEquals(filled, blendFill(before, filled, hole, 1.0))
        val fiveTimes = (1..5).fold(before) { pixels, _ -> blendFill(pixels, filled, hole, 0.4) }
        fun gap(pixels: ByteArray, c: Int) = abs((pixels[c].toInt() and 255) - (filled[c].toInt() and 255))
        // 0.6^5 of the difference is left: under a tenth.
        for (c in 4..6) assertTrue("channel $c", gap(fiveTimes, c) <= gap(before, c) / 10)
    }
}
