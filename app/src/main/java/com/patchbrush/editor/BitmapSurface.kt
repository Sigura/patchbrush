package com.patchbrush.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Build
import androidx.compose.ui.graphics.asImageBitmap
import core.IntRect
import core.Point
import core.brush.averageColor
import core.document.PixelSurface
import core.document.SurfaceFactory
import core.document.composite
import core.inpaint.FillRegion
import core.inpaint.Stroke
import core.inpaint.strokeRegions
import java.nio.ByteBuffer
import kotlin.math.floor

private const val OPAQUE: Byte = -1

/**
 * Exchanges the raw bytes of an ARGB_8888 bitmap: RGBA, premultiplied, in the bitmap's own colour
 * space. getPixels and setPixels would convert through sRGB and change wide-gamut photos.
 */
class BitmapSurface(val bitmap: Bitmap) : PixelSurface {
    override val width = bitmap.width
    override val height = bitmap.height
    override val isOpaque get() = !bitmap.hasAlpha()
    val drawable = bitmap.asImageBitmap()

    private val replace = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }

    /** A copy with the colour space and density of the bitmap, so drawing it back converts nothing. */
    private fun part(area: IntRect) = Bitmap.createBitmap(bitmap, area.x, area.y, area.w, area.h)

    override fun read(area: IntRect): ByteArray {
        val out = ByteArray(area.w * area.h * 4)
        val part = part(area)
        part.copyPixelsToBuffer(ByteBuffer.wrap(out))
        part.recycle()
        return out
    }

    override fun write(area: IntRect, pixels: ByteArray) {
        // The gain map of an Ultra HDR photo would still show what the edit removed.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) bitmap.gainmap = null
        // Photos are opaque, and an opaque bitmap would show an erased pixel as black.
        if (!bitmap.hasAlpha() && (3 until pixels.size step 4).any { pixels[it] != OPAQUE }) bitmap.setHasAlpha(true)
        val part = part(area)
        part.copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
        Canvas(bitmap).drawBitmap(part, area.x.toFloat(), area.y.toFloat(), replace)
        part.recycle()
    }
}

/** Makes surfaces in the colour space of the opened image, so layers can exchange raw bytes. */
class BitmapSurfaces(private val colorSpace: ColorSpace) : SurfaceFactory<BitmapSurface> {
    override fun create(width: Int, height: Int, opaque: Boolean) =
        BitmapSurface(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, !opaque, colorSpace).apply { setHasMipMap(true) })

    override fun copy(surface: BitmapSurface) =
        BitmapSurface(surface.bitmap.copy(Bitmap.Config.ARGB_8888, true).apply { setHasMipMap(true) })
}

/** One pixel that converts between sRGB and the raw bytes of this image. */
private fun BitmapSurface.pixel() =
    Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888, true, bitmap.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB))

/** The three colour channels of an opaque sRGB colour as stored in this image. */
fun BitmapSurface.components(argb: Int): IntArray {
    val raw = ByteArray(4)
    pixel().apply { eraseColor(argb) }.copyPixelsToBuffer(ByteBuffer.wrap(raw))
    return IntArray(3) { raw[it].toInt() and 255 }
}

/** The average sRGB colour of a square of the active layer; null when it is transparent there. */
fun EditorImage.colorAt(p: Point, size: Int): Int? {
    val k = document.width.toDouble() / width
    val area = IntRect(floor(p.x * k).toInt() - size / 2, floor(p.y * k).toInt() - size / 2, size, size)
    val layer = document.active
    val rgb = averageColor(composite(listOf(layer.copy(visible = true)), area)) ?: return null
    val raw = byteArrayOf(rgb[0].toByte(), rgb[1].toByte(), rgb[2].toByte(), OPAQUE)
    return layer.surface.pixel().apply { copyPixelsFromBuffer(ByteBuffer.wrap(raw)) }.getPixel(0, 0)
}

/** What to fill in the active layer, whose box is `box`, for strokes painted in image coordinates. */
fun EditorImage.regionsOf(strokes: List<Stroke>, box: IntRect, marginFactor: Double): List<FillRegion> {
    val k = document.width.toDouble() / width
    val scaled = strokes.map { s -> Stroke(s.points.map { Point(it.x * k - box.x, it.y * k - box.y) }, s.diameter * k) }
    return strokeRegions(scaled, box.w, box.h, marginFactor)
}
