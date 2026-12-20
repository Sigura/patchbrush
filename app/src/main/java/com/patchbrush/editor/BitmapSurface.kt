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
import core.document.PixelSurface
import core.document.SurfaceFactory
import core.inpaint.FillRegion
import core.inpaint.Stroke
import core.inpaint.strokeRegions
import java.nio.ByteBuffer

private const val OPAQUE: Byte = -1

/**
 * Exchanges the raw bytes of an ARGB_8888 bitmap: RGBA, premultiplied, in the bitmap's own colour
 * space. getPixels and setPixels would convert through sRGB and change wide-gamut photos.
 */
class BitmapSurface(val bitmap: Bitmap) : PixelSurface {
    override val width = bitmap.width
    override val height = bitmap.height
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
    override fun create(width: Int, height: Int) =
        BitmapSurface(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, true, colorSpace).apply { setHasMipMap(true) })

    override fun copy(surface: BitmapSurface) =
        BitmapSurface(surface.bitmap.copy(Bitmap.Config.ARGB_8888, true).apply { setHasMipMap(true) })
}

/** What to fill in the bitmap for strokes painted in image coordinates. */
fun EditorImage.regionsOf(strokes: List<Stroke>, marginFactor: Double): List<FillRegion> {
    val k = bitmap.width.toDouble() / width
    val scaled = strokes.map { s -> Stroke(s.points.map { Point(it.x * k, it.y * k) }, s.diameter * k) }
    return strokeRegions(scaled, bitmap.width, bitmap.height, marginFactor)
}
