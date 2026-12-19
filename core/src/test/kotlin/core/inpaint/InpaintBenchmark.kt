package core.inpaint

import core.Point
import core.mask.maskBounds
import core.mask.strokeMask
import org.junit.Test
import java.util.Locale
import java.util.zip.CRC32
import kotlin.math.sin

/** Not part of the default test run: `./gradlew :core:benchmark`. */
class InpaintBenchmark {
    private val w = 4000
    private val h = 3000

    /** Smooth shading, some large shapes and fine grain, like a photo. */
    private fun photo(): ByteArray {
        val d = ByteArray(w * h * 4)
        var noise = 12345
        for (y in 0 until h) {
            for (x in 0 until w) {
                noise = noise * 1103515245 + 12345
                val grain = (noise ushr 16) % 17 - 8
                val wave = 40 * sin(x / 90.0) * sin(y / 70.0) + 25 * sin((x + 2 * y) / 23.0)
                val shape = if ((x / 310 + y / 270) % 3 == 0) 35 else 0
                val i = (y * w + x) * 4
                d[i] = (110 + wave + shape + grain).toInt().coerceIn(0, 255).toByte()
                d[i + 1] = (120 + wave * 0.7 + y * 60.0 / h + grain).toInt().coerceIn(0, 255).toByte()
                d[i + 2] = (100 + x * 80.0 / w - shape + grain).toInt().coerceIn(0, 255).toByte()
                d[i + 3] = -1
            }
        }
        return d
    }

    @Test
    fun timings() {
        val photo = photo()
        println("hole px | crop px   | median ms | min ms | output CRC32")
        for (diameter in listOf(50, 200, 500)) {
            val doc = strokeMask(listOf(Point(2000.0, 1500.0)), diameter.toDouble(), w, h)
            val area = contextRect(maskBounds(doc, w, h)!!, w, h)
            val rgba = ByteArray(area.w * area.h * 4)
            val hole = ByteArray(area.w * area.h)
            for (y in 0 until area.h) {
                val from = (area.y + y) * w + area.x
                photo.copyInto(rgba, y * area.w * 4, from * 4, (from + area.w) * 4)
                doc.copyInto(hole, y * area.w, from, from + area.w)
            }
            repeat(if (diameter == 50) 5 else 1) { inpaint(rgba, area.w, area.h, hole) }
            val crc = CRC32()
            val times = List(5) {
                val start = System.nanoTime()
                val out = inpaint(rgba, area.w, area.h, hole)
                val ms = (System.nanoTime() - start) / 1e6
                crc.reset()
                crc.update(out)
                ms
            }.sorted()
            println(
                String.format(
                    Locale.ROOT, "%7d | %4dx%-4d | %9.0f | %6.0f | %08x",
                    diameter, area.w, area.h, times[2], times[0], crc.value,
                ),
            )
        }
    }
}
