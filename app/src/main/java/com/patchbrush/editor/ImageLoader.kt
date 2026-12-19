package com.patchbrush.editor

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RenderNode
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import core.layer.sampleSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

/** Android refuses to draw bitmaps over 100 MB, which is 25 million pixels at 4 bytes each. */
private const val MAX_PIXELS = 25_000_000L

private fun maxBitmapSide(): Int {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 4096
    val node = RenderNode("size probe")
    val side = node.beginRecording().maximumBitmapWidth
    node.endRecording()
    return side
}

/** Decodes the image upright, scaled down only when the device could not draw it at full size. */
suspend fun loadImage(resolver: ContentResolver, uri: Uri): EditorImage = withContext(Dispatchers.IO) {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.open(uri) { BitmapFactory.decodeStream(it, null, options) }
    val width = options.outWidth
    val height = options.outHeight
    if (width <= 0 || height <= 0) throw IOException("Not a readable image")
    options.inSampleSize = sampleSize(width, height, maxBitmapSide(), MAX_PIXELS)
    options.inJustDecodeBounds = false
    options.inMutable = true
    val decoded = resolver.open(uri) { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IOException("Not a readable image")
    val orientation = resolver.open(uri) {
        ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }
    val matrix = orientationMatrix(orientation)
    val bitmap = if (matrix.isIdentity) {
        decoded
    } else {
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    }
    bitmap.setHasMipMap(true)
    val onItsSide = orientation in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
    EditorImage(bitmap, if (onItsSide) height else width, if (onItsSide) width else height)
}

private fun <T> ContentResolver.open(uri: Uri, read: (InputStream) -> T): T =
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
