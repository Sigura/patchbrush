package core.mask

import core.IntRect
import core.Point
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

class TapSelectionTest {
    private fun rect(w: Int, h: Int, r: IntRect) =
        ByteArray(w * h) { if (it % w in r.x until r.x + r.w && it / w in r.y until r.y + r.h) 1 else 0 }

    /** Black, with a white object. */
    private fun photo(objectAt: IntRect): (IntRect) -> ByteArray = { area ->
        ByteArray(area.w * area.h * 4) { i ->
            val x = area.x + i / 4 % area.w
            val y = area.y + i / 4 / area.w
            if (i % 4 == 3 || x in objectAt.x until objectAt.x + objectAt.w && y in objectAt.y until objectAt.y + objectAt.h) -1 else 0
        }
    }

    /** Is sure of every white pixel. */
    private val whiteIsTheObject = { input: FloatArray -> FloatArray(TAP_SIDE * TAP_SIDE) { input[it * 4] } }

    private fun taps(input: FloatArray) = (0 until TAP_SIDE * TAP_SIDE).filter { input[it * 4 + 3] != 0f }.map { it % TAP_SIDE to it / TAP_SIDE }

    @Test
    fun theTapIsAPlusAtItsPlaceInTheArea() {
        val black = photo(IntRect(0, 0, 0, 0))
        assertEquals(listOf(256 to 127, 255 to 128, 256 to 128, 257 to 128, 256 to 129), taps(tapInput(IntRect(0, 0, 2048, 1024), Point(1025.0, 257.0), black)))
        assertEquals(listOf(0 to 0, 1 to 0, 0 to 1), taps(tapInput(IntRect(100, 50, 1024, 1024), Point(100.0, 50.0), black)))
    }

    @Test
    fun theColorsAreScaledDownEvenly() {
        val stripes = { area: IntRect -> ByteArray(area.w * area.h * 4) { if (it % 4 == 3 || (area.x + it / 4 % area.w) / 4 % 2 == 0) -1 else 0 } }
        val input = tapInput(IntRect(0, 0, 4096, 600), Point(0.0, 0.0), stripes)
        for (i in 600 until 100_000 step 1001) if (i % TAP_SIDE in 2 until TAP_SIDE - 2) assertEquals(0.5f, input[i * 4], 0.01f)
    }

    @Test
    fun theMaskComesBackAtTheSizeAndPlaceOfTheArea() {
        val area = IntRect(300, 100, 1024, 2048)
        val sure = FloatArray(TAP_SIDE * TAP_SIDE) { if (it % TAP_SIDE in 100 until 200 && it / TAP_SIDE in 50 until 60) 1f else 0f }
        assertEquals(IntRect(500, 300, 200, 40), maskBounds(tapMask(sure, area, 2000, 2400), 2000, 2400))
    }

    @Test
    fun aSecondLookFindsTheExactEdges() {
        val thing = IntRect(2001, 1503, 301, 203)
        var looks = 0
        val mask = selectObject(4000, 3000, Point(2100.0, 1600.0), 0, photo(thing), { looks++; whiteIsTheObject(it) })
        assertEquals(2, looks)
        assertArrayEquals(rect(4000, 3000, thing), mask)
    }

    @Test
    fun theCloseUpStaysInTheImageAndIsSkippedWhenItShowsLittleMore() {
        assertEquals(IntRect(0, 0, 900, 900), closeUp(IntRect(0, 0, 600, 300), Point(10.0, 10.0), 4000, 3000))
        assertEquals(IntRect(3488, 2488, 512, 512), closeUp(IntRect(3900, 2900, 100, 100), Point(3950.0, 2950.0), 4000, 3000))
        assertNull(closeUp(IntRect(500, 500, 2500, 2000), Point(600.0, 600.0), 4000, 3000))
        assertNull(closeUp(IntRect(10, 10, 50, 50), Point(20.0, 20.0), 600, 400))
    }

    @Test
    fun theTapStaysInTheCloseUpWhenTheModelFindsSomethingElse() {
        val area = closeUp(IntRect(100, 100, 50, 50), Point(1500.0, 120.0), 4000, 3000)!!
        assertTrue(1500 in area.x until area.x + area.w && 120 in area.y until area.y + area.h)
    }

    @Test
    fun nothingFoundGivesAnEmptyMask() {
        val mask = selectObject(900, 700, Point(5.0, 5.0), 3, photo(IntRect(0, 0, 0, 0)), whiteIsTheObject)
        assertNull(maskBounds(mask, 900, 700))
    }

    @Test
    fun theMaskGrowsOnAllSidesUpToTheBorder() {
        assertArrayEquals(rect(40, 30, IntRect(7, 5, 11, 10)), growMask(rect(40, 30, IntRect(10, 8, 5, 4)), 40, 30, 3))
        assertArrayEquals(rect(40, 30, IntRect(0, 25, 4, 5)), growMask(rect(40, 30, IntRect(0, 28, 1, 2)), 40, 30, 3))
        val two = rect(40, 30, IntRect(5, 5, 1, 1)).also { it[5 * 40 + 20] = 1 }
        assertEquals(2 * 9, growMask(two, 40, 30, 1).count { it.toInt() == 1 })
    }

    @Test
    fun stopsWhenCancelled() {
        assertThrows(CancellationException::class.java) {
            selectObject(900, 700, Point(5.0, 5.0), 3, photo(IntRect(0, 0, 9, 9)), whiteIsTheObject) { true }
        }
    }

    @Test
    fun masksAgreeByTheirCommonShare() {
        val a = rect(10, 10, IntRect(0, 0, 4, 1))
        assertEquals(1.0, maskAgreement(a, a), 0.0)
        assertEquals(0.6, maskAgreement(a, rect(10, 10, IntRect(1, 0, 4, 1))), 1e-9)
        assertEquals(0.0, maskAgreement(a, ByteArray(100)), 0.0)
        assertEquals(1.0, maskAgreement(ByteArray(100), ByteArray(100)), 0.0)
    }
}
