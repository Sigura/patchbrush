package com.patchbrush.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.util.Log
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntSize
import core.IntRect
import core.Point
import core.brush.averageColor
import core.document.SurfaceFactory
import core.document.composite
import core.inpaint.FillRegion
import core.inpaint.Stroke
import core.inpaint.strokeRegions
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max

private const val OPAQUE: Byte = -1

/**
 * Exchanges the raw bytes of an ARGB_8888 bitmap: RGBA, premultiplied, in the bitmap's own colour
 * space. getPixels and setPixels would convert through sRGB and change wide-gamut photos.
 */
class BitmapSurface(val bitmap: Bitmap, reduced: List<Bitmap> = emptyList()) : PlatformSurface {
    override val width = bitmap.width
    override val height = bitmap.height
    override val isOpaque get() = !bitmap.hasAlpha()
    val drawable = bitmap.asImageBitmap()
    override val kind get() = BitmapSurfaces(bitmap.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB))

    /**
     * The bitmap at 1/2, 1/4 and so on, empty until [reduce]. Drawing a large photo from them when
     * zoomed out keeps most of it out of the graphics memory.
     */
    @Volatile
    var reduced: List<Bitmap> = reduced
        private set

    private val replace = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    private val halve = Paint(replace).apply { isFilterBitmap = true }

    /** A copy with the colour space and density of the bitmap, so drawing it back converts nothing. */
    private fun part(area: IntRect) = Bitmap.createBitmap(bitmap, area.x, area.y, area.w, area.h)

    override fun read(area: IntRect): ByteArray {
        val out = ByteArray(area.w * area.h * 4)
        val part = part(area)
        part.copyPixelsToBuffer(ByteBuffer.wrap(out))
        part.recycle()
        return out
    }

    @Synchronized
    override fun write(area: IntRect, pixels: ByteArray) {
        // The gain map of an Ultra HDR photo would still show what the edit removed.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) bitmap.gainmap = null
        // Photos are opaque, and an opaque bitmap would show an erased pixel as black.
        if (!bitmap.hasAlpha() && (3 until pixels.size step 4).any { pixels[it] != OPAQUE }) bitmap.setHasAlpha(true)
        val part = part(area)
        part.copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
        Canvas(bitmap).drawBitmap(part, area.x.toFloat(), area.y.toFloat(), replace)
        part.recycle()
        refresh(reduced, area)
    }

    override fun copyFrom(from: PlatformSurface, x: Int, y: Int) {
        Canvas(bitmap).drawBitmap(from.bitmap, x.toFloat(), y.toFloat(), null)
    }

    /** Makes the reduced bitmaps, which later writes keep up to date. */
    @Synchronized
    fun reduce() {
        if (reduced.isNotEmpty()) return
        val space = bitmap.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
        val made = (1..REDUCED_LEVELS).map {
            Bitmap.createBitmap(reducedSide(width, it), reducedSide(height, it), Bitmap.Config.ARGB_8888, true, space)
        }
        // Scaling by half needs no mipmaps, and Android would make all of them again after every change.
        bitmap.setHasMipMap(false)
        refresh(made, IntRect(0, 0, width, height))
        reduced = made
    }

    private fun refresh(levels: List<Bitmap>, area: IntRect) {
        var from = bitmap
        val changed = RectF(area.x.toFloat(), area.y.toFloat(), (area.x + area.w).toFloat(), (area.y + area.h).toFloat())
        for (to in levels) {
            val scale = Matrix().apply { setScale(to.width.toFloat() / from.width, to.height.toFloat() / from.height) }
            scale.mapRect(changed)
            // Smoothing reaches one pixel further.
            changed.set(floor(changed.left) - 1, floor(changed.top) - 1, ceil(changed.right) + 1, ceil(changed.bottom) + 1)
            Canvas(to).apply { clipRect(changed) }.drawBitmap(from, scale, halve)
            from = to
        }
    }
}

/** Makes surfaces in the colour space of the opened image, so layers can exchange raw bytes. */
class BitmapSurfaces(private val colorSpace: ColorSpace) : SurfaceFactory<PlatformSurface> {
    override fun create(width: Int, height: Int, opaque: Boolean) =
        BitmapSurface(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, !opaque, colorSpace).apply { setHasMipMap(true) })

    override fun copy(surface: PlatformSurface): PlatformSurface {
        val from = surface as BitmapSurface
        return BitmapSurface(from.bitmap.mutableCopy().apply { setHasMipMap(from.reduced.isEmpty()) }, from.reduced.map { it.mutableCopy() })
    }

    private fun Bitmap.mutableCopy() = copy(Bitmap.Config.ARGB_8888, true)
}

val PlatformSurface.bitmap: Bitmap get() = (this as BitmapSurface).bitmap

private val PlatformSurface.bitmapSurface get() = this as BitmapSurface

fun EditorImage(background: Bitmap, openedWidth: Int, openedHeight: Int, source: ImageSource? = null, limits: ImageLimits = ImageLimits()) =
    EditorImage(ImageSurface(BitmapSurface(background)), openedWidth, openedHeight, source, limits, background.isUltraHdr)

val ImageSurface.colorSpace: ColorSpace get() = tiles[0].surface.bitmap.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)

/** Prepares drawing at any zoom. Slow for a new surface, so call it off the main thread. */
fun ImageSurface.reduce() {
    if (tiles.size == 1) return
    try {
        tiles.forEach { it.surface.bitmapSurface.reduce() }
    } catch (e: OutOfMemoryError) {
        // Only drawing gets slower. The edit that made the surface is done and must not count as failed.
        Log.w("Patchbrush", "No memory for reduced bitmaps", e)
    }
}

/** Replaces all pixels with those of `bitmap`, moved by `matrix`. */
fun ImageSurface.fillFrom(bitmap: Bitmap, matrix: Matrix) {
    val paint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    for (tile in tiles) {
        val moved = Matrix(matrix).apply { postTranslate(-tile.area.x.toFloat(), -tile.area.y.toFloat()) }
        Canvas(tile.surface.bitmap).drawBitmap(bitmap, moved, paint)
    }
}

/** A copy of `area` as one bitmap, which can be too large to be drawn on the screen. */
fun ImageSurface.toBitmap(area: IntRect = IntRect(0, 0, width, height), space: ColorSpace = colorSpace): Bitmap {
    val out = Bitmap.createBitmap(area.w, area.h, Bitmap.Config.ARGB_8888, !isOpaque, space)
    val canvas = Canvas(out)
    for (tile in tiles) canvas.drawBitmap(tile.surface.bitmap, (tile.area.x - area.x).toFloat(), (tile.area.y - area.y).toFloat(), null)
    return out
}

private const val REDUCED_LEVELS = 5

private fun reducedSide(side: Int, level: Int) = max(1, ((side - 1) shr level) + 1)

/** Draws the whole surface in its own pixels; `scale` is the size of one of them on the screen. */
fun DrawScope.drawSurface(surface: ImageSurface, scale: Float, smooth: Boolean = true) {
    val only = surface.tiles.singleOrNull()
    if (only != null) {
        val quality = if (smooth) FilterQuality.Medium else FilterQuality.None
        return drawImage(only.surface.bitmapSurface.drawable, dstSize = IntSize(surface.width, surface.height), filterQuality = quality)
    }
    val level = floor(log2(1 / scale)).toInt().coerceIn(0, REDUCED_LEVELS)
    val canvas = drawContext.canvas.nativeCanvas
    val shown = Rect()
    if (!canvas.getClipBounds(shown)) return
    // Smooth edges would let the background shine through between two tiles.
    val paint = Paint().apply { isAntiAlias = false; isFilterBitmap = smooth }
    for ((area, part) in surface.tiles.map { it.area to it.surface.bitmapSurface }) {
        val target = Rect(area.x, area.y, area.x + area.w, area.y + area.h)
        if (!Rect.intersects(shown, target)) continue
        canvas.drawBitmap(part.reduced.getOrNull(level - 1) ?: part.bitmap, null, target, paint)
    }
}

/** One pixel that converts between sRGB and the raw bytes of this image. */
private fun ImageSurface.pixel() = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888, true, colorSpace)

/** The three colour channels of an opaque sRGB colour as stored in this image. */
fun ImageSurface.components(argb: Int): IntArray {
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
    val scaled = strokes.map { s -> Stroke(s.points.map { Point(it.x * k - box.x, it.y * k - box.y) }, s.diameter * k, s.shares) }
    return strokeRegions(scaled, box.w, box.h, marginFactor)
}
