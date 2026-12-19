package core.inpaint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

/** Golden files written by the web editor's inpaint.ts at vsgallery b590e25. */
class InpaintFixturesTest {
    private fun resource(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/inpaint/$name")) { "Missing fixture $name" }.use { it.readBytes() }

    @Test
    fun matchesTheWebEditor() = Workers(1).use { compareAll(it) }

    @Test
    fun matchesTheWebEditorWithSeveralThreads() = Workers(4, minParallelTargets = 0).use { compareAll(it) }

    private fun compareAll(workers: Workers) {
        val index = String(resource("index.jsonl")).trim().lines()
        assertEquals(8, index.size)
        for (line in index) {
            fun int(key: String) = Regex("\"$key\":(\\d+)").find(line)!!.groupValues[1].toInt()
            val name = Regex("\"name\":\"([^\"]+)\"").find(line)!!.groupValues[1]
            val input = resource("$name.input.rgba")
            val hole = resource("$name.hole.mask")
            val golden = resource("$name.output.rgba")
            val out = inpaint(input, int("width"), int("height"), hole, InpaintOptions(int("patchRadius"), int("seed")), workers)
            assertEquals(golden.size, out.size)
            var worst = 0
            for (i in out.indices) {
                if (hole[i / 4].toInt() == 0) {
                    assertEquals("$name: byte $i outside the hole changed", input[i], out[i])
                } else {
                    worst = max(worst, abs((out[i].toInt() and 0xff) - (golden[i].toInt() and 0xff)))
                }
            }
            println("fixture $name: largest difference $worst")
            assertTrue("$name: hole differs by $worst levels", worst <= 1)
        }
    }
}
