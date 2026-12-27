package core.inpaint

import core.IntRect
import core.image
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

class NeuralFillTest {
    private val plane = NEURAL_SIDE * NEURAL_SIDE

    private fun rect(w: Int, h: Int, r: IntRect) =
        ByteArray(w * h) { if (it % w in r.x until r.x + r.w && it / w in r.y until r.y + r.h) 1 else 0 }

    private fun flat(w: Int, h: Int, vararg color: Int) = image(w, h) { _, _ -> color }

    private fun at(input: FloatArray, channel: Int, x: Int, y: Int) = input[channel * plane + y * NEURAL_SIDE + x]

    private fun red(pixels: ByteArray, w: Int, x: Int, y: Int) = pixels[(y * w + x) * 4].toInt() and 255

    @Test
    fun theAreaIsASquareThatIsMovedAtTheBorder() {
        fun area(hole: IntRect, w: Int = 4000, h: Int = 3000) = neuralRegion(rect(w, h, hole), w, h)?.area
        assertEquals(IntRect(1000, 500, 2000, 2000), area(IntRect(1600, 1300, 800, 400)))
        assertEquals(IntRect(0, 0, 2000, 2000), area(IntRect(0, 0, 800, 800)))
        assertEquals(IntRect(2000, 1000, 2000, 2000), area(IntRect(3200, 2200, 800, 800)))
        assertEquals(IntRect(1754, 1254, 512, 512), area(IntRect(2000, 1500, 20, 20)))
        assertEquals(IntRect(0, 0, 300, 200), area(IntRect(10, 10, 20, 20), 300, 200))
        assertNull(area(IntRect(0, 0, 0, 0)))
    }

    @Test
    fun theHoleKeepsItsPlaceInTheArea() {
        val region = neuralRegion(rect(1000, 800, IntRect(900, 700, 100, 100)), 1000, 800)!!
        assertEquals(IntRect(488, 288, 512, 512), region.area)
        assertArrayEquals(rect(512, 512, IntRect(412, 412, 100, 100)), region.hole)
    }

    @Test
    fun theHolesOfSeveralRegionsShareOneSquare() {
        val left = FillRegion(IntRect(10, 20, 4, 3), rect(4, 3, IntRect(1, 1, 2, 1)))
        val right = FillRegion(IntRect(900, 700, 2, 2), ByteArray(4) { 1 })
        val joined = joinedHoles(listOf(left, right), 1000, 800)
        assertArrayEquals(rect(1000, 800, IntRect(11, 21, 2, 1)).also { it[700 * 1000 + 900] = 1; it[700 * 1000 + 901] = 1; it[701 * 1000 + 900] = 1; it[701 * 1000 + 901] = 1 }, joined)
        assertEquals(IntRect(0, 0, 1000, 800), neuralRegion(joined, 1000, 800)?.area)
    }

    @Test
    fun theInputMarksTheHoleAndHidesItsPixels() {
        val input = neuralInput(flat(512, 512, 255, 0, 51, 255), 512, 512, rect(512, 512, IntRect(100, 200, 10, 10)))
        assertEquals(4 * plane, input.size)
        assertEquals(listOf(0.5f, 1f, -1f, -0.6f), (0..3).map { at(input, it, 99, 200) })
        assertEquals(listOf(-0.5f, 0f, 0f, 0f), (0..3).map { at(input, it, 100, 200) })
    }

    @Test
    fun scalingDownDoesNotMixTheHoleIntoItsSurroundings() {
        val w = 1500
        val hole = rect(w, w, IntRect(601, 601, 100, 100))
        val photo = image(w, w) { x, y -> if (hole[y * w + x].toInt() != 0) intArrayOf(255, 255, 255, 255) else intArrayOf(0, 0, 0, 255) }
        val input = neuralInput(photo, w, w, hole)
        for (i in 0 until plane) if (input[i] > 0) assertEquals(-1f, input[plane + i], 1e-4f)
        assertEquals(-0.5f, at(input, 0, 222, 222))
        assertEquals(0.5f, at(input, 0, 190, 222))
    }

    @Test
    fun theModelMakesUpWhatIsMissingFromTheSquare() {
        val input = neuralInput(flat(512, 256, 255, 255, 255, 255), 512, 256, ByteArray(512 * 256))
        assertEquals(listOf(-0.5f, 0.5f, 0.5f, -0.5f), listOf(127, 128, 383, 384).map { at(input, 0, 5, it) })
    }

    @Test
    fun anImageComesBackAtItsOwnSizeAndPlace() {
        for ((w, h) in listOf(512 to 512, 1200 to 900, 300 to 200)) {
            val photo = image(w, h) { x, y -> intArrayOf(x * 200 / w, y * 200 / h, 90, 255) }
            val known = neuralInput(photo, w, h, ByteArray(w * h))
            val filled = neuralResult(photo, w, h, ByteArray(w * h) { 1 }, known.copyOfRange(plane, 4 * plane))
            for (y in 10 until h - 10 step 7) for (x in 10 until w - 10 step 7) for (c in 0..3) {
                val i = (y * w + x) * 4 + c
                assertEquals("$w x $h at $x, $y", (photo[i].toInt() and 255).toFloat(), (filled[i].toInt() and 255).toFloat(), 2f)
            }
        }
    }

    @Test
    fun onlyTheHoleChangesAndItsEdgeIsSoft() {
        val w = 512
        val hole = rect(w, w, IntRect(100, 100, 50, 50))
        val photo = flat(w, w, 0, 0, 0, 255)
        val filled = neuralResult(photo, w, w, hole, FloatArray(3 * plane) { 1f })
        assertEquals(listOf(0, 64, 128, 191, 255, 255), (99..104).map { red(filled, w, it, 125) })
        for (i in hole.indices) if (hole[i].toInt() == 0) assertEquals(0, filled[i * 4].toInt())
    }

    @Test
    fun aHoleAtTheBorderOfTheImageIsNotSoftThere() {
        val filled = neuralResult(flat(512, 512, 0, 0, 0, 255), 512, 512, rect(512, 512, IntRect(0, 100, 50, 50)), FloatArray(3 * plane) { 1f })
        assertEquals(255, red(filled, 512, 0, 125))
    }

    @Test
    fun stopsWithoutSurroundingsAndWhenCancelled() {
        val photo = flat(60, 60, 9, 9, 9, 255)
        assertThrows(NotEnoughSurroundingsException::class.java) { neuralInput(photo, 60, 60, ByteArray(3600) { 1 }) }
        assertThrows(CancellationException::class.java) { neuralInput(photo, 60, 60, ByteArray(3600)) { true } }
    }
}
