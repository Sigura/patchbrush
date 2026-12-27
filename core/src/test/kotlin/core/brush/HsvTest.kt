package core.brush

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class HsvTest {
    @Test
    fun primariesAndGreysHaveTheirHueSaturationAndValue() {
        assertArrayEquals(floatArrayOf(0f, 1f, 1f), hsvOf(0xFFFF0000.toInt()), 1e-6f)
        assertArrayEquals(floatArrayOf(120f, 1f, 1f), hsvOf(0xFF00FF00.toInt()), 1e-6f)
        assertArrayEquals(floatArrayOf(240f, 1f, 1f), hsvOf(0xFF0000FF.toInt()), 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 128 / 255f), hsvOf(0xFF808080.toInt()), 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), hsvOf(0xFF000000.toInt()), 1e-6f)
    }

    @Test
    fun everyColourComesBackFromItsHsv() {
        val steps = (0..255 step 15) + 255
        for (r in steps) for (g in steps) for (b in steps) {
            val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            assertEquals(Integer.toHexString(argb), argb, argbOf(hsvOf(argb)))
        }
    }
}
