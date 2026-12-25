package core.brush

import core.IntRect
import core.document.ArraySurface
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class StrokesTest {
    private val red = intArrayOf(255, 0, 0)

    private fun solid(w: Int, h: Int, vararg rgba: Int) = ArraySurface(w, h) { rgba[it % 4] }

    private fun tip(diameter: Double = 10.0, hardness: Double = 1.0, spacing: Double = 0.1, flow: Double = 1.0, opacity: Double = 1.0) =
        Tip(diameter, hardness, spacing, flow, opacity)

    private fun ArraySurface.pixel(x: Int, y: Int) = read(IntRect(x, y, 1, 1)).map { it.toInt() and 255 }

    private fun points(vararg xy: Pair<Double, Double>) = xy.map { DabPoint(it.first, it.second, 1.0) }

    @Test
    fun aHardStrokeFillsItsPathAndNothingElseAcrossTiles() {
        val surface = solid(600, 300, 10, 20, 30, 255)
        BrushStroke(surface, tip(20.0), null, red).draw(points(200.0 to 250.0, 400.0 to 250.0))
        for (y in 220 until 280) for (x in 180 until 420) {
            val px = x + 0.5
            val distance = hypot(px - px.coerceIn(200.0, 400.0), y + 0.5 - 250)
            if (distance <= 9) assertEquals("$x $y", listOf(255, 0, 0, 255), surface.pixel(x, y))
            if (distance > 10.5) assertEquals("$x $y", listOf(10, 20, 30, 255), surface.pixel(x, y))
        }
    }

    @Test
    fun spacingPlacesSeparateDabs() {
        val surface = solid(100, 20, 0, 0, 0, 255)
        BrushStroke(surface, tip(4.0, spacing = 5.0), null, red).draw(points(10.0 to 10.0, 70.0 to 10.0))
        val painted = (0 until 100).filter { surface.pixel(it, 10)[0] == 255 }
        assertEquals("a dab every 20 px", listOf(10, 30, 50, 70), painted.filter { it - 1 in painted })
    }

    @Test
    fun opacityLimitsAStrokeThatCrossesItselfAndFlowBuildsUp() {
        val once = solid(40, 40, 0, 0, 0, 255)
        BrushStroke(once, tip(opacity = 0.5), null, red).draw(points(10.0 to 20.0, 30.0 to 20.0, 10.0 to 20.0))
        assertEquals(128, once.pixel(20, 20)[0])

        val dab = solid(40, 40, 0, 0, 0, 255)
        val stroke = BrushStroke(dab, tip(spacing = 1.0, flow = 0.5), null, red)
        stroke.draw(points(20.0 to 20.0))
        assertEquals(128, dab.pixel(20, 20)[0])
        stroke.draw(points(30.0 to 20.0, 20.0 to 20.0))
        assertEquals("a second dab covers half of the rest", 191, dab.pixel(20, 20)[0])
    }

    @Test
    fun pressureScalesSizeAndFlowOnlyWhenSwitchedOn() {
        fun tip(diameter: Double, flow: Double, opacity: Double, size: Boolean = false, byFlow: Boolean = false) =
            Tip(diameter, 0.5, 0.2, flow, opacity, pressureSize = size, pressureFlow = byFlow)
        for (kind in 0..3) {
            fun draw(tip: Tip, pressure: Double): ByteArray {
                val surface = bands()
                val stroke = when (kind) {
                    0 -> BrushStroke(surface, tip, null, red)
                    1 -> BrushStroke(surface, tip, null, null)
                    2 -> CloneStroke(surface, tip, null, 30, 0)
                    else -> WetStroke(surface, tip, null, red, 0.5, 0.5)
                }
                stroke.draw(listOf(DabPoint(10.0, 20.0, pressure), DabPoint(70.0, 20.0, pressure)))
                return surface.data
            }
            val full = draw(tip(20.0, 0.8, 0.8), 1.0)
            assertArrayEquals("kind $kind: off", full, draw(tip(20.0, 0.8, 0.8), 0.5))
            assertArrayEquals("kind $kind: full pressure", full, draw(tip(20.0, 0.8, 0.8, size = true, byFlow = true), 1.0))
            assertArrayEquals("kind $kind: size", draw(tip(10.0, 0.8, 0.8), 1.0), draw(tip(20.0, 0.8, 0.8, size = true), 0.5))
            // Wet paint also drags less, which is what its opacity does.
            val weaker = if (kind == 3) tip(20.0, 0.8, 0.4) else tip(20.0, 0.4, 0.8)
            assertArrayEquals("kind $kind: flow", draw(weaker, 1.0), draw(tip(20.0, 0.8, 0.8, byFlow = true), 0.5))
        }
    }

    @Test
    fun aDotGetsTheHighestPressureAndALineStartsWithTheFirst() {
        fun tip() = Tip(20.0, 1.0, 0.1, 1.0, 1.0, pressureSize = true)
        val expected = solid(60, 60, 0, 0, 0, 255)
        BrushStroke(expected, tip(20.0), null, red).draw(points(30.0 to 30.0))

        val dot = solid(60, 60, 0, 0, 0, 255)
        BrushStroke(dot, tip(), null, red).run {
            draw(listOf(DabPoint(30.0, 30.0, 0.1), DabPoint(30.0, 30.0, 1.0), DabPoint(30.0, 30.0, 0.2)))
            finish()
        }
        assertArrayEquals(expected.data, dot.data)

        val line = solid(60, 60, 0, 0, 0, 255)
        BrushStroke(line, tip(), null, red).run {
            draw(listOf(DabPoint(10.0, 30.0, 0.2), DabPoint(50.0, 30.0, 1.0)))
            finish()
        }
        assertEquals("a thin start", listOf(0, 0, 0, 255), line.pixel(10, 34))
        assertEquals("the landing itself is painted", 255, line.pixel(10, 30)[0])
    }

    @Test
    fun aSoftTipFadesTowardsItsEdge() {
        val surface = solid(60, 60, 0, 0, 0, 255)
        BrushStroke(surface, tip(40.0, hardness = 0.0), null, red).draw(points(30.0 to 30.0))
        val row = (30 until 52).map { surface.pixel(it, 30)[0] }
        assertEquals(row.sortedDescending(), row)
        assertTrue(row.first() > 240 && row[10] in 100..155 && row.last() == 0)
    }

    @Test
    fun aSquareTipCoversItsCornersAndAFlatOneRunsFromLowerLeftToUpperRight() {
        fun dot(shape: TipShape) = solid(60, 60, 0, 0, 0, 255).also {
            BrushStroke(it, Tip(20.0, 1.0, 0.1, 1.0, 1.0, shape = shape), null, red).draw(points(30.0 to 30.0))
        }
        val round = dot(TipShape.ROUND)
        val square = dot(TipShape.SQUARE)
        val flat = dot(TipShape.FLAT)
        assertEquals(0, round.pixel(38, 38)[0])
        assertEquals(255, square.pixel(38, 38)[0])
        assertEquals(0, square.pixel(41, 30)[0])
        assertEquals("upper right", 255, flat.pixel(35, 25)[0])
        assertEquals("lower left", 255, flat.pixel(24, 35)[0])
        assertEquals("across the chisel", 0, flat.pixel(35, 35)[0])
        assertEquals(255, round.pixel(35, 35)[0])
    }

    @Test
    fun theEraserLeavesTransparency() {
        val surface = solid(40, 40, 200, 100, 50, 255)
        BrushStroke(surface, tip(opacity = 0.5), null, null).draw(points(20.0 to 20.0))
        assertEquals("premultiplied, so all channels go down", listOf(100, 50, 25, 128), surface.pixel(20, 20))
        BrushStroke(surface, tip(), null, null).draw(points(20.0 to 20.0))
        assertEquals(listOf(0, 0, 0, 0), surface.pixel(20, 20))
    }

    @Test
    fun restoringBringsBackTheSourceByOpacityAndLeavesTheRest() {
        val surface = solid(40, 40, 200, 100, 50, 255)
        val source = solid(40, 40, 0, 0, 0, 0).also { it.write(IntRect(0, 0, 40, 20), solid(40, 20, 10, 20, 30, 255).data) }
        RestoreStroke(surface, tip(opacity = 0.5), null, source).draw(points(20.0 to 10.0))
        assertEquals(listOf(105, 60, 40, 255), surface.pixel(20, 10))
        RestoreStroke(surface, tip(), null, source).draw(points(20.0 to 10.0, 20.0 to 30.0))
        assertEquals(listOf(10, 20, 30, 255), surface.pixel(20, 10))
        assertEquals("transparent where the source is", listOf(0, 0, 0, 0), surface.pixel(20, 30))
        assertEquals(listOf(200, 100, 50, 255), surface.pixel(2, 30))
    }

    /** Four vertical bands of 20 px, each in its own colour. */
    private fun bands() = ArraySurface(80, 40) { if (it % 4 == 3) 255 else (it / 4 % 80 / 20 + 1) * 50 + it % 4 }

    @Test
    fun cloneCopiesTheOldPixelsEvenWhereTheStrokeWasAlready() {
        val surface = bands()
        // Source 20 px to the left: the stroke runs over its own source.
        CloneStroke(surface, tip(), null, -20, 0).draw(points(30.0 to 20.0, 50.0 to 20.0))
        assertEquals(listOf(50, 51, 52, 255), surface.pixel(30, 20))
        assertEquals("not the first band again", listOf(100, 101, 102, 255), surface.pixel(50, 20))
        assertEquals(listOf(100, 101, 102, 255), surface.pixel(30, 30))
    }

    @Test
    fun cloneCanReadAnotherSourceAndSkipsItsTransparentParts() {
        val surface = bands()
        val half = CloneStroke(surface, tip(opacity = 0.5), null, 0, 0) { _, area ->
            ByteArray(area.w * area.h * 4) { if ((area.y + it / 4 / area.w) < 20) 0 else if (it % 4 == 3) 255.toByte() else 0 }
        }
        half.draw(points(10.0 to 20.0))
        assertEquals(listOf(50, 51, 52, 255), surface.pixel(10, 18))
        assertEquals(listOf(25, 26, 26, 255), surface.pixel(10, 21))
    }

    @Test
    fun wetPaintDragsColoursAlongAndMixesInTheBrushColour() {
        fun stroke(wetness: Double, mix: Double) = ArraySurface(80, 40) { if (it % 4 == 3) 255 else if (it / 4 % 80 < 40) 200 else 0 }
            .also { WetStroke(it, tip(), null, red, wetness, mix).draw(points(30.0 to 20.0, 60.0 to 20.0)) }
        val smudged = stroke(1.0, 0.0)
        assertTrue("grey is dragged over the edge", smudged.pixel(44, 20)[0] > 60)
        assertEquals("no brush colour", smudged.pixel(44, 20)[0], smudged.pixel(44, 20)[1])
        assertEquals(255, smudged.pixel(44, 20)[3])
        val dry = stroke(0.0, 0.0)
        assertArrayEquals(stroke(0.0, 0.0).data, dry.data)
        assertEquals(0, dry.pixel(44, 20)[0])
        val mixed = stroke(0.5, 0.5).pixel(50, 20)
        assertTrue("$mixed is red", mixed[0] > 200 && mixed[1] < 20)
    }

    @Test
    fun everyStrokeStaysInsideTheSelectionAndCanBeTakenBack() {
        val mask = ByteArray(30 * 10) { if (it % 30 < 15) 1 else 0 }
        for (kind in 0..3) {
            val surface = bands()
            val before = surface.data.copyOf()
            val clip = Clip(mask, 30, left = 20, top = 15)
            val stroke = when (kind) {
                0 -> BrushStroke(surface, tip(), clip, red)
                1 -> BrushStroke(surface, tip(), clip, null)
                2 -> CloneStroke(surface, tip(), clip, 30, 0)
                else -> WetStroke(surface, tip(), clip, red, 0.5, 0.5)
            }
            stroke.draw(points(5.0 to 20.0, 75.0 to 20.0))
            val changed = surface.data.indices.filter { surface.data[it] != before[it] }.map { it / 4 }.toSet()
            assertTrue("kind $kind paints", changed.isNotEmpty())
            assertTrue("kind $kind", changed.all { it % 80 in 20 until 35 && it / 80 in 15 until 25 })
            stroke.revert()
            assertArrayEquals(before, surface.data)
        }
    }

    @Test
    fun theAverageIgnoresTransparentPixels() {
        // One opaque pixel, one at half opacity and one transparent, premultiplied.
        val pixels = listOf(200, 100, 0, 255, 100, 50, 0, 128, 0, 0, 0, 0).map { it.toByte() }.toByteArray()
        assertArrayEquals(intArrayOf(200, 100, 0), averageColor(pixels))
        assertNull(averageColor(ByteArray(8)))
    }

    @Test
    fun aLineGetsWiderWhereThePenPausesAndIsPressedHarder() {
        fun rows(surface: ArraySurface, x: Int) = (0 until 60).count { surface.pixel(x, it)[0] == 255 }
        val surface = solid(120, 60, 0, 0, 0, 255)
        val stroke = BrushStroke(surface, Tip(20.0, 1.0, 0.1, 1.0, 1.0, pressureSize = true), null, red)
        stroke.draw(listOf(DabPoint(10.0, 30.0, 0.2), DabPoint(60.0, 30.0, 0.2)))
        assertEquals(4, rows(surface, 57))
        assertTrue("the round end", rows(surface, 60) <= 4)
        assertNull("lighter", stroke.draw(listOf(DabPoint(60.0, 30.0, 0.1))))
        val changed = stroke.draw(listOf(DabPoint(60.0, 30.0, 1.0)))!!
        assertTrue("$changed", changed.x in 48..50 && changed.w in 20..24)
        val dot = solid(120, 60, 0, 0, 0, 255)
        BrushStroke(dot, tip(20.0), null, red).draw(points(60.0 to 30.0))
        assertEquals("as wide as a dot at full pressure", rows(dot, 60), rows(surface, 60))
        assertEquals("the line before", 4, rows(surface, 40))
        stroke.draw(listOf(DabPoint(61.0, 30.0, 0.2), DabPoint(110.0, 30.0, 0.2)))
        stroke.finish()
        assertEquals("the line after", 4, rows(surface, 90))
    }

    @Test
    fun pressingHarderInPlaceChangesNothingWhenTheTipIgnoresPressure() {
        val surface = solid(80, 40, 0, 0, 0, 255)
        val stroke = BrushStroke(surface, tip(flow = 0.5), null, red)
        stroke.draw(listOf(DabPoint(10.0, 20.0, 0.2), DabPoint(40.0, 20.0, 0.2)))
        val before = surface.data.copyOf()
        assertNull(stroke.draw(listOf(DabPoint(40.0, 20.0, 1.0))))
        assertArrayEquals(before, surface.data)
    }
}
