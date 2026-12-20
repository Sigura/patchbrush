package core.document

import core.IntRect
import core.mask.maskBounds
import kotlin.math.max
import kotlin.math.min

/** RGBA of one layer as placed in a w×h document, also when it is hidden. */
fun placedPixels(layer: Layer<*>, w: Int, h: Int): ByteArray = composite(listOf(layer.copy(visible = true)), IntRect(0, 0, w, h))

/**
 * Makes the pixels of a layer transparent where `mask` is set. The mask covers a document of width
 * `w`; the layer is not scaled. Empty when they do not meet.
 */
fun clearedPixels(layer: Layer<*>, mask: ByteArray, w: Int): List<PixelChange> {
    val bounds = maskBounds(mask, w, mask.size / w) ?: return emptyList()
    val left = layer.place.x.toInt()
    val top = layer.place.y.toInt()
    val x0 = max(0, bounds.x - left)
    val y0 = max(0, bounds.y - top)
    val area = IntRect(
        x0, y0,
        min(layer.surface.width, bounds.x + bounds.w - left) - x0,
        min(layer.surface.height, bounds.y + bounds.h - top) - y0,
    )
    if (area.w <= 0 || area.h <= 0) return emptyList()
    val pixels = layer.surface.read(area)
    for (y in 0 until area.h) {
        val row = (top + area.y + y) * w + left + area.x
        for (x in 0 until area.w) {
            if (mask[row + x].toInt() != 0) ((y * area.w + x) * 4).let { pixels.fill(0, it, it + 4) }
        }
    }
    return listOf(PixelChange(area, pixels))
}

/**
 * The visible layers in pixels of the active one, which is not scaled. `untouched` stands in for
 * its surface while a stroke changes that.
 */
fun visiblePixels(layers: List<Layer<*>>, active: Layer<*>, untouched: PixelSurface, area: IntRect): ByteArray {
    val shown = layers.map { if (it.id == active.id) Layer(it.id, it.name, untouched, it.place, it.visible) else it }
    return composite(shown, area.copy(x = area.x + active.place.x.toInt(), y = area.y + active.place.y.toInt()))
}
