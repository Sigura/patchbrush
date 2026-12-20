package core.brush

import core.LRect
import core.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StrokeBoundsTest {
    private val points = listOf(Point(10.0, 20.0), Point(50.0, 30.0), Point(40.0, 60.0))
    private val radii = listOf(5.0, 1.0, 10.0)

    @Test
    fun coversEveryDisc() {
        assertEquals(LRect(5.0, 15.0, 46.0, 55.0), strokeBounds(points, radii))
    }

    @Test
    fun canStartLater() {
        assertEquals(LRect(30.0, 29.0, 21.0, 41.0), strokeBounds(points, radii, from = 1))
        assertNull(strokeBounds(points, radii, from = 3))
    }
}
