package core.view

import core.IntRect
import core.LRect
import core.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ViewTransformTest {
    private val bounds = ViewBounds(4000.0, 3000.0, 1000.0, 2000.0)
    private val keep = 50.0

    private fun assertPoint(x: Double, y: Double, p: Point) {
        assertEquals(x, p.x, 1e-6)
        assertEquals(y, p.y, 1e-6)
    }

    @Test
    fun mapsImageToScreenAndBack() {
        val t = ViewTransform(2.5, -30.0, 12.0)
        assertPoint(-5.0, 62.0, t.toScreen(Point(10.0, 20.0)))
        assertPoint(10.0, 20.0, t.toImage(Point(-5.0, 62.0)))
        assertPoint(123.4, -56.7, t.toImage(t.toScreen(Point(123.4, -56.7))))
    }

    @Test
    fun fitCentresTheWholeImage() {
        assertEquals(ViewTransform(0.25, 0.0, 625.0), bounds.fit)
        assertEquals("small images stop at the largest scale", MAX_SCALE, ViewBounds(4.0, 4.0, 1000.0, 1000.0).fitScale, 0.0)
    }

    @Test
    fun zoomKeepsTheImagePointUnderTheFocus() {
        val focus = Point(300.0, 900.0)
        val before = bounds.fit.toImage(focus)
        val zoomed = bounds.zoom(bounds.fit, 3.0, focus, 0.0, 0.0, keep)
        assertEquals(0.75, zoomed.scale, 1e-9)
        assertPoint(before.x, before.y, zoomed.toImage(focus))
        val panned = bounds.zoom(bounds.fit, 3.0, focus, 20.0, -10.0, keep)
        assertPoint(before.x, before.y, panned.toImage(Point(320.0, 890.0)))
    }

    @Test
    fun scaleStaysBetweenHalfFitAnd32() {
        val centre = Point(500.0, 1000.0)
        assertEquals(0.125, bounds.zoom(bounds.fit, 0.001, centre, 0.0, 0.0, keep).scale, 0.0)
        assertEquals(32.0, bounds.zoom(bounds.fit, 1e6, centre, 0.0, 0.0, keep).scale, 0.0)
    }

    @Test
    fun imageCannotLeaveTheView() {
        val right = bounds.clamp(ViewTransform(0.25, 1e6, 1e6), keep)
        assertEquals(ViewTransform(0.25, 950.0, 1950.0), right)
        val left = bounds.clamp(ViewTransform(0.25, -1e6, -1e6), keep)
        assertEquals(ViewTransform(0.25, 50.0 - 1000.0, 50.0 - 750.0), left)
    }

    @Test
    fun aPointerPastTheEdgeMovesTheImageOnlyUntilItEnds() {
        val t = ViewTransform(0.5, -100.0, 250.0)
        assertEquals(t, bounds.pushed(t, Point(0.0, 2000.0)))
        assertEquals(t.copy(tx = -70.0), bounds.pushed(t, Point(-30.0, 5.0)))
        assertEquals(t.copy(tx = 0.0), bounds.pushed(t, Point(-300.0, 5.0)))
        assertEquals(t.copy(tx = -130.0), bounds.pushed(t, Point(1030.0, 5.0)))
        assertEquals(t.copy(tx = -1000.0), bounds.pushed(t, Point(9000.0, 5.0)))
        assertEquals("the whole height is in view", t, bounds.pushed(t, Point(500.0, -30.0)))
        assertEquals("the whole height is in view", t, bounds.pushed(t, Point(500.0, 2030.0)))
    }

    @Test
    fun resizeKeepsTheScaleAndTheImagePointAtTheCentre() {
        val t = bounds.zoom(bounds.fit, 4.0, Point(200.0, 800.0), 0.0, 0.0, keep)
        val centre = t.toImage(Point(500.0, 1000.0))
        val rotated = bounds.copy(viewW = 2000.0, viewH = 1000.0)
        val after = rotated.resizedFrom(bounds, t, keep)
        assertEquals(t.scale, after.scale, 0.0)
        assertPoint(centre.x, centre.y, after.toImage(Point(1000.0, 500.0)))
    }

    @Test
    fun aSmallImageCanBeShownAt100Percent() {
        val b = ViewBounds(400.0, 300.0, 1600.0, 1200.0)
        assertEquals(1.0, b.zoom(b.fit, 0.25, Point(800.0, 600.0), 0.0, 0.0, 96.0).scale, 1e-9)
        assertEquals(1.0, b.zoom(b.fit, 0.1, Point(800.0, 600.0), 0.0, 0.0, 96.0).scale, 1e-9)
    }

    @Test
    fun theScreenAreaHasWholePixelsAndAMargin() {
        val t = ViewTransform(0.5, 10.25, -3.0)
        assertEquals(IntRect(10, -3, 6, 5), t.screenArea(LRect(0.0, 0.0, 10.0, 10.0), margin = 0))
        assertEquals(IntRect(8, -5, 10, 9), t.screenArea(LRect(0.0, 0.0, 10.0, 10.0), margin = 2))
    }

    @Test
    fun theSurfacePartCoversWhatTheScreenShows() {
        val t = ViewTransform(0.5, 10.0, 20.0)
        val whole = LRect(0.0, 0.0, 1000.0, 800.0)
        // Screen 110..130 is 200..240 of the document.
        assertEquals(IntRect(199, 199, 42, 42), surfacePart(IntRect(110, 120, 20, 20), t, whole, 1000, 800, step = 1))
        assertEquals(IntRect(192, 192, 49, 49), surfacePart(IntRect(110, 120, 20, 20), t, whole, 1000, 800, step = 32))
        assertEquals("ends with the surface", IntRect(0, 0, 21, 21), surfacePart(IntRect(0, 10, 20, 20), t, whole, 1000, 800, step = 32))
        assertNull(surfacePart(IntRect(0, 0, 5, 5), t, whole, 1000, 800, step = 32))
    }

    @Test
    fun theSurfacePartOfAScaledLayerIsInItsOwnPixels() {
        val t = ViewTransform(1.0, 0.0, 0.0)
        val place = LRect(100.0, 100.0, 400.0, 200.0)
        assertEquals(IntRect(49, 99, 12, 22), surfacePart(IntRect(200, 200, 20, 20), t, place, 200, 200, step = 1))
    }
}
