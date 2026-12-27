package com.patchbrush.editor

import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import core.IntRect
import core.document.SurfaceFactory
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

private fun rgba(width: Int, height: Int) = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)

/** The raw bytes of a Skia bitmap: RGBA, premultiplied, in sRGB, as `core` expects them. */
class SkiaSurface(val bitmap: Bitmap) : PlatformSurface {
    override val width = bitmap.width
    override val height = bitmap.height
    override val kind: SurfaceFactory<PlatformSurface> get() = SkiaSurfaces
    val drawable = bitmap.asComposeImageBitmap()

    override fun read(area: IntRect): ByteArray =
        checkNotNull(bitmap.readPixels(rgba(area.w, area.h), area.w * 4, area.x, area.y)) { "Pixels of $area could not be read" }

    @Synchronized
    override fun write(area: IntRect, pixels: ByteArray) {
        val part = Bitmap()
        part.installPixels(rgba(area.w, area.h), pixels, area.w * 4)
        Canvas(bitmap).writePixels(part, area.x, area.y)
        part.close()
        bitmap.notifyPixelsChanged()
    }

    @Synchronized
    override fun copyFrom(from: PlatformSurface, x: Int, y: Int) {
        Canvas(bitmap).writePixels((from as SkiaSurface).bitmap, x, y)
        bitmap.notifyPixelsChanged()
    }
}

object SkiaSurfaces : SurfaceFactory<PlatformSurface> {
    override fun create(width: Int, height: Int, opaque: Boolean): PlatformSurface =
        SkiaSurface(Bitmap().apply { allocPixels(rgba(width, height)); erase(0) })

    override fun copy(surface: PlatformSurface): PlatformSurface {
        val from = surface as SkiaSurface
        return create(from.width, from.height).also { it.copyFrom(from, 0, 0) }
    }
}

actual fun DrawScope.drawSurface(surface: ImageSurface, scale: Float, smooth: Boolean) {
    val quality = if (smooth) FilterQuality.Medium else FilterQuality.None
    for (tile in surface.tiles) {
        val part = tile.surface as SkiaSurface
        drawImage(
            part.drawable, dstOffset = IntOffset(tile.area.x, tile.area.y), dstSize = IntSize(tile.area.w, tile.area.h), filterQuality = quality,
        )
    }
}
