package com.patchbrush.editor

import android.app.ActivityManager
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.RenderNode
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import core.document.SizeLimit
import core.document.TiledSurfaces
import core.layer.sampleSize
import core.format.isAnimated
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Android refuses to draw bitmaps over 100 MB, which is 25 million pixels at 4 bytes each. */
const val MAX_PIXELS = 25_000_000L

fun maxBitmapSide(): Int {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 4096
    val node = RenderNode("size probe")
    val side = node.beginRecording().maximumBitmapWidth
    node.endRecording()
    return side
}

/** `bitmap` is for one bitmap that can be drawn, `pixels` for a whole image made of them. */
class ImageLimits(val bitmap: SizeLimit = SizeLimit(maxBitmapSide(), MAX_PIXELS), val pixels: Long = bitmap.pixels) {
    fun surfaces(colorSpace: ColorSpace) = TiledSurfaces(BitmapSurfaces(colorSpace), bitmap)
}

/**
 * Bitmaps are in native memory, and an image needs up to 20 bytes there for each pixel: 4 bytes for
 * the layer, for the original kept for comparing and for what an undo step brings back, each a third
 * more with the reduced bitmaps, and 4 bytes for the copy that is saved. A third of the memory of
 * the device is set aside for this. Further layers are not counted.
 *
 * A selection is one byte per pixel on the Java heap, and changing it needs the old and the new one.
 * They may take half of the heap, because undo steps take another quarter.
 *
 * All windows run in one process and share this budget: a new image gets what is left after
 * `heldPixels`, the sizes at which the images of the other windows were opened. One bitmap is always
 * allowed, so many windows together can go over the budget. An image that another window is still
 * decoding is not counted.
 */
fun memoryPixels(deviceBytes: Long, heapBytes: Long, heldPixels: Long = 0): Long =
    max(MAX_PIXELS, min(deviceBytes / 3 / 20, heapBytes / 2 / 2) - heldPixels)

fun Context.imageLimits(heldPixels: Long = 0): ImageLimits {
    val memory = ActivityManager.MemoryInfo()
    getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    return ImageLimits(pixels = memoryPixels(memory.totalMem, Runtime.getRuntime().maxMemory(), heldPixels))
}

val Bitmap.isUltraHdr: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && hasGainmap()

/** Decodes the image upright, scaled down only when the device has too little memory for its full size. */
suspend fun loadImage(
    resolver: ContentResolver,
    uri: Uri,
    writable: Boolean = false,
    mayAsk: Boolean = false,
    limits: ImageLimits = ImageLimits(),
    target: Uri = uri,
): EditorImage = withContext(Dispatchers.IO) {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.open(uri) { BitmapFactory.decodeStream(it, null, options) }
    val width = options.outWidth
    val height = options.outHeight
    if (width <= 0 || height <= 0) throw IOException("Not a readable image")
    options.inSampleSize = sampleSize(width, height, Int.MAX_VALUE, limits.pixels)
    options.inJustDecodeBounds = false
    options.inMutable = true
    val decoded = resolver.open(uri) { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IOException("Not a readable image")
    val isUltraHdr = decoded.isUltraHdr
    val exif = resolver.open(uri) { ExifInterface(it) }
    val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    // Only one frame of an animation is decoded, so the file must not be replaced with it.
    val replaceable = (writable || mayAsk) && !resolver.open(uri, ::isAnimated)
    val source = ImageSource(
        uri, displayName(resolver, uri), options.outMimeType, writable && replaceable, exif.keptTags(), mayAsk && replaceable, target,
    )
    val matrix = orientationMatrix(orientation)
    val onItsSide = orientation in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
    val surface = if (limits.bitmap.allows(decoded.width, decoded.height)) {
        val bitmap = if (matrix.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        bitmap.setHasMipMap(true)
        ImageSurface(BitmapSurface(bitmap))
    } else {
        ensureActive()
        tiled(decoded, matrix, limits)
    }
    EditorImage(surface, if (onItsSide) height else width, if (onItsSide) width else height, source, limits, isUltraHdr)
}

/** Moves the pixels of `decoded`, turned by `matrix`, into bitmaps that can be drawn. */
private fun tiled(decoded: Bitmap, matrix: Matrix, limits: ImageLimits): ImageSurface {
    val bounds = RectF(0f, 0f, decoded.width.toFloat(), decoded.height.toFloat())
    matrix.mapRect(bounds)
    val upright = Matrix(matrix).apply { postTranslate(-bounds.left, -bounds.top) }
    val surfaces = limits.surfaces(decoded.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB))
    val surface = surfaces.create(bounds.width().roundToInt(), bounds.height().roundToInt(), opaque = !decoded.hasAlpha())
    surface.fillFrom(decoded, upright)
    decoded.recycle()
    surface.reduce()
    return surface
}

internal fun displayName(resolver: ContentResolver, uri: Uri): String {
    val name = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && it.moveToFirst()) it.getString(column) else null
        }
    } catch (_: UnsupportedOperationException) {
        null // Providers do not have to support queries.
    } catch (_: IllegalArgumentException) {
        null
    }
    return name ?: uri.lastPathSegment ?: "image"
}

internal fun <T> ContentResolver.open(uri: Uri, read: (InputStream) -> T): T =
    (openInputStream(uri) ?: throw IOException("The provider returned no data")).use(read)

private fun orientationMatrix(orientation: Int): Matrix = Matrix().apply {
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
    }
}
