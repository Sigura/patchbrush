package core.document

import core.IntRect
import core.LRect
import core.intersect
import core.mask.maskBounds
import kotlin.math.max
import kotlin.math.min

/** RGBA of one layer as placed in the document, also when it is hidden. */
fun placedPixels(layer: Layer<*>, area: IntRect): ByteArray = composite(listOf(layer.copy(visible = true)), area)

/**
 * Makes the pixels of a layer transparent where `mask` is set. The mask covers a document of width
 * `w`; the layer is not scaled. Empty when they do not meet.
 */
fun clearedPixels(layer: Layer<*>, mask: ByteArray, w: Int): List<PixelChange> {
    val bounds = maskBounds(mask, w, mask.size / w) ?: return emptyList()
    val left = layer.box.x
    val top = layer.box.y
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

/** Makes `pixels` of `area` transparent where the mask of a document of width `w` is 0. The area is inside the document. */
internal fun keepSelected(pixels: ByteArray, area: IntRect, mask: ByteArray, w: Int) {
    for (y in 0 until area.h) {
        val row = (area.y + y) * w + area.x
        for (x in 0 until area.w) {
            if (mask[row + x].toInt() == 0) ((y * area.w + x) * 4).let { pixels.fill(0, it, it + 4) }
        }
    }
}

/**
 * The visible layers in pixels of the active one, which is not scaled. `untouched` stands in for
 * its surface while a stroke changes that.
 */
fun visiblePixels(layers: List<Layer<*>>, active: Layer<*>, untouched: PixelSurface, area: IntRect): ByteArray {
    val shown = layers.map { if (it.id == active.id) Layer(it.id, it.name, untouched, it.place, it.visible) else it }
    return composite(shown, area.copy(x = area.x + active.box.x, y = area.y + active.box.y))
}

/** RGBA of one layer in pixels of its box, also when it is hidden or scaled. */
fun layerPixels(layer: Layer<*>, area: IntRect): ByteArray {
    val box = layer.box
    val place = LRect(box.x.toDouble(), box.y.toDouble(), box.w.toDouble(), box.h.toDouble())
    return composite(listOf(layer.copy(place = place, visible = true)), area.copy(x = area.x + box.x, y = area.y + box.y))
}

/** The part of a mask of a document of width `w` that covers `area`; 0 outside the document. */
fun cropMask(mask: ByteArray, w: Int, area: IntRect): ByteArray {
    val h = mask.size / w
    if (area == IntRect(0, 0, w, h)) return mask
    val out = ByteArray(area.w * area.h)
    val part = intersect(area, IntRect(0, 0, w, h)) ?: return out
    for (y in part.y until part.y + part.h) {
        mask.copyInto(out, (y - area.y) * area.w + part.x - area.x, y * w + part.x, y * w + part.x + part.w)
    }
    return out
}
