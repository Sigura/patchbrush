package core.layer

import core.IntRect
import core.LRect
import core.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CropTest {
    private val start = LRect(20.0, 20.0, 40.0, 30.0)

    @Test
    fun aFreeHandleMovesOnlyItsOwnSides() {
        fun drag(handle: CropHandle, x: Double, y: Double) = resizeFrame(start, handle, x, y, null, 100.0, 80.0)
        assertEquals(LRect(10.0, 5.0, 50.0, 45.0), drag(CropHandle.NW, 10.0, 5.0))
        assertEquals(LRect(20.0, 20.0, 70.0, 30.0), drag(CropHandle.E, 90.0, 0.0))
        assertEquals(LRect(20.0, 10.0, 40.0, 40.0), drag(CropHandle.N, 0.0, 10.0))
        assertEquals("stops at the edge", LRect(20.0, 20.0, 80.0, 60.0), drag(CropHandle.SE, 500.0, 500.0))
        assertEquals("never turns inside out", LRect(59.0, 20.0, 1.0, 30.0), drag(CropHandle.W, 90.0, 0.0))
    }

    @Test
    fun everyHandleKeepsTheRatioInsideTheDocument() {
        for (ratio in listOf(1.0, 4 / 3.0, 9 / 16.0, 16 / 9.0)) {
            val frame = fitRatio(LRect(30.0, 30.0, 30.0, 30.0), ratio)
            for (handle in CropHandle.entries) for (x in listOf(-50.0, 10.0, 45.0, 90.0, 400.0)) for (y in listOf(-50.0, 10.0, 45.0, 70.0, 400.0)) {
                val r = resizeFrame(frame, handle, x, y, ratio, 100.0, 80.0)
                assertEquals("$handle $x $y", ratio, r.w / r.h, 1e-9)
                assertTrue("$handle $x $y: $r", r.x >= -1e-9 && r.y >= -1e-9 && r.x + r.w <= 100 + 1e-9 && r.y + r.h <= 80 + 1e-9)
            }
        }
    }

    @Test
    fun theResultIsSnappedDownAroundTheMiddle() {
        assertEquals(IntRect(0, 0, 100, 80), cropResult(LRect(0.0, 0.0, 100.0, 80.0), 1, 100, 80))
        assertEquals(IntRect(2, 0, 96, 80), cropResult(LRect(0.0, 0.0, 100.0, 80.0), 8, 100, 80))
        assertEquals(IntRect(18, 8, 64, 64), cropResult(LRect(0.0, 0.0, 100.0, 80.0), 64, 100, 80))
        assertEquals("a small frame becomes one multiple", IntRect(31, 11, 64, 64), cropResult(LRect(60.0, 40.0, 6.0, 6.0), 64, 100, 80))
        assertNull(cropResult(LRect(0.0, 0.0, 50.0, 50.0), 64, 50, 50))
    }

    @Test
    fun aRatioGivesTheLargestFrameAndMovingStaysInside() {
        assertEquals(LRect(10.0, 0.0, 80.0, 80.0), fitRatio(LRect(0.0, 0.0, 100.0, 80.0), 1.0))
        assertEquals(LRect(60.0, 0.0, 40.0, 30.0), moveFrame(start, 500.0, -500.0, 100.0, 80.0))
    }

    @Test
    fun aFrameSlidesAlongTheAxisWithRoomAndStaysInside() {
        assertEquals(LRect(20.0, 0.0, 80.0, 80.0), slideFrame(LRect(10.0, 0.0, 80.0, 80.0), 0.1, 100.0, 80.0))
        assertEquals(LRect(0.0, 2.0, 80.0, 80.0), slideFrame(LRect(0.0, 10.0, 80.0, 80.0), -0.08, 80.0, 100.0))
        assertEquals(LRect(20.0, 0.0, 80.0, 80.0), slideFrame(LRect(10.0, 0.0, 80.0, 80.0), 1.0, 100.0, 80.0))
    }

    @Test
    fun aFrameStartsInTheMiddleAndScalesAroundItsCentre() {
        val middle = middleFrame(400.0, 300.0)
        assertEquals(LRect(170.0, 120.0, 60.0, 60.0), middle)
        assertEquals(LRect(155.0, 120.0, 90.0, 60.0), scaleFrame(middle, 1.5, 1.0, 400.0, 300.0))
        assertEquals("not larger than the document", LRect(170.0, 0.0, 60.0, 300.0), scaleFrame(middle, 1.0, 100.0, 400.0, 300.0))
        assertEquals("not smaller than 1%", LRect(198.5, 120.0, 3.0, 60.0), scaleFrame(middle, 0.0, 1.0, 400.0, 300.0))
        assertEquals("moved back inside", LRect(0.0, 0.0, 80.0, 40.0), scaleFrame(LRect(0.0, 0.0, 40.0, 40.0), 2.0, 1.0, 400.0, 300.0))
    }

    @Test
    fun theNearestHandleWins() {
        assertEquals(CropHandle.NW, handleAt(start, Point(21.0, 22.0), 24.0))
        assertEquals(CropHandle.N, handleAt(start, Point(38.0, 18.0), 24.0))
        assertNull(handleAt(start, Point(40.0, 35.0), 10.0))
    }
}
