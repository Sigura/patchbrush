package com.patchbrush.editor

import android.graphics.Bitmap
import android.os.Bundle
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import core.Point
import core.view.ViewBounds
import core.view.ViewTransform

/** `width` and `height` are the real size of the image; `bitmap` can be smaller. */
class EditorImage(val bitmap: Bitmap, val width: Int, val height: Int) {
    val drawable = bitmap.asImageBitmap()
}

/** A painted path in image coordinates. */
class HealStroke(val diameter: Double) {
    val points = mutableStateListOf<Point>()
}

/** Pointer position in canvas pixels; `touch` is true while a finger covers it. */
data class BrushCursor(val x: Float, val y: Float, val touch: Boolean)

/** What the canvas shows. Lives in the ViewModel, so it outlives layout changes and rotation. */
@Stable
class CanvasState {
    var image by mutableStateOf<EditorImage?>(null)
        private set
    var view by mutableStateOf(ViewTransform(1.0, 0.0, 0.0))
        private set
    var stroke by mutableStateOf<HealStroke?>(null)
    var cursor by mutableStateOf<BrushCursor?>(null)
    var comparing by mutableStateOf(false)

    private var size = IntSize.Zero

    /** True until the user zooms or pans: the image then follows the window size. */
    private var fitted = true

    private fun bounds(size: IntSize): ViewBounds? {
        val i = image ?: return null
        if (size.width == 0 || size.height == 0) return null
        return ViewBounds(i.width.toDouble(), i.height.toDouble(), size.width.toDouble(), size.height.toDouble())
    }

    /** `saved` is a view stored by [saveView] for the same image. */
    fun show(image: EditorImage, saved: Bundle? = null) {
        this.image = image
        stroke = null
        fitted = true
        if (saved == null) {
            bounds(size)?.let { view = it.fit }
            return
        }
        val current = size
        fitted = saved.getBoolean("fitted")
        view = ViewTransform(saved.getDouble("scale"), saved.getDouble("tx"), saved.getDouble("ty"))
        size = IntSize(saved.getInt("w"), saved.getInt("h"))
        if (current != IntSize.Zero) resize(current)
    }

    fun saveView() = Bundle().apply {
        putBoolean("fitted", fitted)
        putDouble("scale", view.scale)
        putDouble("tx", view.tx)
        putDouble("ty", view.ty)
        putInt("w", size.width)
        putInt("h", size.height)
    }

    fun resize(newSize: IntSize) {
        if (newSize.width == 0 || newSize.height == 0) return
        val old = bounds(size)
        size = newSize
        val now = bounds(newSize) ?: return
        view = if (fitted || old == null) now.fit else now.resizedFrom(old, view, KEEP_VISIBLE)
    }

    fun zoomBy(factor: Float, focusX: Float, focusY: Float, panX: Float = 0f, panY: Float = 0f) {
        val b = bounds(size) ?: return
        fitted = false
        view = b.zoom(view, factor.toDouble(), Point(focusX.toDouble(), focusY.toDouble()), panX.toDouble(), panY.toDouble(), KEEP_VISIBLE)
    }

    fun panBy(dx: Float, dy: Float) = zoomBy(1f, 0f, 0f, dx, dy)

    /** Switches between the whole image and 100% around the given point. */
    fun toggleFit(focusX: Float, focusY: Float) {
        val b = bounds(size) ?: return
        if (fitted) {
            zoomBy((1 / view.scale).toFloat(), focusX, focusY)
        } else {
            fitted = true
            view = b.fit
        }
    }

    fun toImage(x: Float, y: Float): Point = view.toImage(Point(x.toDouble(), y.toDouble()))

    private companion object {
        /** Screen pixels of the image that always stay in view. */
        const val KEEP_VISIBLE = 96.0
    }
}
