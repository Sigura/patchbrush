package core.document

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
}
