package core.layer

import core.LRect
import core.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LayerMathTest {
    private fun rect(x: Int, y: Int, w: Int, h: Int) = LRect(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble())

    @Test
    fun resizeByCornerKeepsTheOppositeCornerAndOptionallyTheAspectRatio() {
        val r = rect(10, 10, 100, 50)
        assertEquals(rect(10, 10, 140, 70), resizeByCorner(r, Corner.SE, 150.0, 80.0, false))
        assertEquals(rect(60, 0, 50, 60), resizeByCorner(r, Corner.NW, 60.0, 0.0, false))
        assertEquals(rect(10, 10, 200, 100), resizeByCorner(r, Corner.SE, 210.0, 70.0, true))
        assertEquals(rect(10, 59, 1, 1), resizeByCorner(r, Corner.NE, 0.0, 100.0, false))
    }

    @Test
    fun flipRectAndRotateRectMapLayerPlacementWithTheDocument() {
        val r = rect(10, 20, 30, 40)
        assertEquals(rect(60, 20, 30, 40), flipRect(r, true, 100.0, 200.0))
        assertEquals(rect(10, 140, 30, 40), flipRect(r, false, 100.0, 200.0))
        assertEquals(rect(140, 10, 40, 30), rotateRect(r, true, 100.0, 200.0))
        assertEquals(rect(20, 60, 40, 30), rotateRect(r, false, 100.0, 200.0))
        assertEquals(r, rotateRect(rotateRect(r, true, 100.0, 200.0), false, 200.0, 100.0))
    }

    @Test
    fun fitScaleIntersectRectAndUnionRect() {
        assertEquals(0.5, fitScale(200.0, 100.0, 100.0, 100.0), 0.0)
        assertEquals(1.0, fitScale(50.0, 50.0, 100.0, 100.0), 0.0)
        assertEquals(rect(5, 0, 5, 5), intersectRect(rect(0, 0, 10, 10), rect(5, -5, 10, 10)))
        assertNull(intersectRect(rect(0, 0, 1, 1), rect(1, 0, 1, 1)))
        assertEquals(rect(0, -2, 4, 3), unionRect(rect(0, 0, 1, 1), rect(3, -2, 1, 1)))
    }

    @Test
    fun aPastedLayerGoesAroundThePointWithItsCentreInTheDocument() {
        assertEquals(rect(150, 125, 100, 50), pastedPlace(100, 50, 400, 300))
        assertEquals(rect(0, 30, 400, 240), pastedPlace(1000, 600, 400, 300))
        assertEquals(rect(30, 35, 100, 50), pastedPlace(100, 50, 400, 300, Point(80.0, 60.0)))
        assertEquals(rect(-50, 275, 100, 50), pastedPlace(100, 50, 400, 300, Point(-900.0, 900.0)))
    }

    @Test
    fun sampleSizeRespectsTheSideAndThePixelLimit() {
        assertEquals(1, sampleSize(4096, 3000, 4096, 25_000_000))
        assertEquals(2, sampleSize(3000, 8000, 4096, 25_000_000))
        assertEquals(4, sampleSize(12000, 9000, 4096, 25_000_000))
        assertEquals(2, sampleSize(8000, 6000, 16384, 25_000_000))
    }
}
