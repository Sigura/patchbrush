package core.document

import core.IntRect
import core.LRect
import core.mask.rectMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerPixelsTest {
    private val layer = Layer(1, "a", ArraySurface(4, 4) { 255 }, LRect(2.0, 1.0, 4.0, 4.0))

    @Test
    fun clearingTouchesOnlyTheSelectedPixelsOfAMovedLayer() {
        val change = clearedPixels(layer, rectMask(10, 8, LRect(0.0, 0.0, 4.0, 3.0)), 10).single()
        layer.surface.write(change.area, change.pixels)
        for (i in 0 until 16) {
            val selected = i % 4 < 2 && i / 4 < 2
            assertEquals("pixel $i", if (selected) 0 else 255, layer.surface.data[i * 4 + 3].toInt() and 255)
        }
    }

    @Test
    fun aSelectionBesideTheLayerClearsNothing() {
        assertTrue(clearedPixels(layer, rectMask(10, 8, LRect(6.0, 5.0, 4.0, 3.0)), 10).isEmpty())
        assertTrue(clearedPixels(layer, ByteArray(80), 10).isEmpty())
    }

    @Test
    fun theVisiblePixelsShowTheActiveLayerAsItWasBeforeTheStroke() {
        val below = Layer(2, "b", ArraySurface(10, 8) { if (it % 4 == 3) 255 else 40 }, LRect(0.0, 0.0, 10.0, 8.0))
        val untouched = ArraySurface(4, 4) { if (it / 4 % 4 == 0) 0 else 90 + it % 4 * 55 }
        val row = visiblePixels(listOf(below, layer), layer, untouched, IntRect(-1, 0, 3, 1)).map { it.toInt() and 255 }
        assertEquals("below, through the transparent pixel, the layer", listOf(40, 40, 90), listOf(row[0], row[4], row[8]))
    }

    @Test
    fun aMaskIsCutToTheLayer() {
        val mask = ByteArray(12) { it.toByte() }
        assertEquals(listOf<Byte>(0, 4, 5, 0, 8, 9), cropMask(mask, 4, IntRect(-1, 1, 3, 2)).toList())
    }
}
