package core.view

import core.IntRect
import core.LRect
import core.Point
import core.intersect
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

const val MAX_SCALE = 32.0

/** Image pixel (x, y) is drawn at screen pixel (x·scale + tx, y·scale + ty). */
data class ViewTransform(val scale: Double, val tx: Double, val ty: Double) {
    fun toScreen(p: Point) = Point(p.x * scale + tx, p.y * scale + ty)

    fun toImage(p: Point) = Point((p.x - tx) / scale, (p.y - ty) / scale)

    /** The whole screen pixels that `r` touches, and `margin` more on each side. */
    fun screenArea(r: LRect, margin: Int): IntRect {
        val x = floor(r.x * scale + tx).toInt() - margin
        val y = floor(r.y * scale + ty).toInt() - margin
        return IntRect(x, y, ceil((r.x + r.w) * scale + tx).toInt() + margin - x, ceil((r.y + r.h) * scale + ty).toInt() + margin - y)
    }
}

/**
 * The part of a `w` x `h` surface that has to be drawn to show the screen pixels of `shown`; null when
 * it lies outside. `place` is where the document has the surface, `view` shows the document. The part
 * starts at multiples of `step`, so that reduced copies of it have the same pixels as those of the surface.
 */
fun surfacePart(shown: IntRect, view: ViewTransform, place: LRect, w: Int, h: Int, step: Int): IntRect? {
    val sx = view.scale * place.w / w
    val sy = view.scale * place.h / h
    val left = view.tx + place.x * view.scale
    val top = view.ty + place.y * view.scale
    // One more pixel for smoothing.
    val x = Math.floorDiv(floor((shown.x - left) / sx).toInt() - 1, step) * step
    val y = Math.floorDiv(floor((shown.y - top) / sy).toInt() - 1, step) * step
    val right = ceil((shown.x + shown.w - left) / sx).toInt() + 1
    val bottom = ceil((shown.y + shown.h - top) / sy).toInt() + 1
    return intersect(IntRect(x, y, right - x, bottom - y), IntRect(0, 0, w, h))
}

/** Sizes of the image and of the view showing it. */
data class ViewBounds(val imageW: Double, val imageH: Double, val viewW: Double, val viewH: Double) {
    val fitScale: Double get() = min(MAX_SCALE, min(viewW / imageW, viewH / imageH))

    val fit: ViewTransform get() = centred(fitScale)

    /** Half the fitted size, or 100% where that is smaller. */
    private val minScale: Double get() = min(1.0, fitScale / 2)

    private fun centred(scale: Double) =
        ViewTransform(scale, (viewW - imageW * scale) / 2, (viewH - imageH * scale) / 2)

    /** Keeps the scale between [minScale] and [MAX_SCALE], and at least `keep` screen pixels of the image in view. */
    fun clamp(t: ViewTransform, keep: Double): ViewTransform {
        val scale = t.scale.coerceIn(minScale, MAX_SCALE)
        return ViewTransform(scale, clampAxis(t.tx, imageW * scale, viewW, keep), clampAxis(t.ty, imageH * scale, viewH, keep))
    }

    private fun clampAxis(offset: Double, image: Double, view: Double, keep: Double): Double {
        val visible = min(keep, min(image, view))
        return offset.coerceIn(visible - image, view - visible)
    }

    /** Scales by `factor` with the image point under `focus` staying under it, then pans. */
    fun zoom(t: ViewTransform, factor: Double, focus: Point, panX: Double, panY: Double, keep: Double): ViewTransform {
        val scale = (t.scale * factor).coerceIn(minScale, MAX_SCALE)
        val anchor = t.toImage(focus)
        return clamp(ViewTransform(scale, focus.x - anchor.x * scale + panX, focus.y - anchor.y * scale + panY), keep)
    }

    /** The same scale, with the image point at the centre of the `old` view at the centre of this one. */
    fun resizedFrom(old: ViewBounds, t: ViewTransform, keep: Double): ViewTransform =
        clamp(t.copy(tx = t.tx + (viewW - old.viewW) / 2, ty = t.ty + (viewH - old.viewH) / 2), keep)

    /** Moves the image by how far `pointer` is past an edge of the view, until the image ends there. */
    fun pushed(t: ViewTransform, pointer: Point) =
        t.copy(tx = t.tx + push(pointer.x, t.tx, imageW * t.scale, viewW), ty = t.ty + push(pointer.y, t.ty, imageH * t.scale, viewH))

    private fun push(to: Double, offset: Double, image: Double, view: Double): Double = when {
        to < 0 -> min(-to, max(0.0, -offset))
        to > view -> -min(to - view, max(0.0, offset + image - view))
        else -> 0.0
    }
}
