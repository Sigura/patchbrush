package com.patchbrush.editor

import android.content.ContentResolver
import android.graphics.Bitmap
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private const val QUALITY = 95

enum class ImageFormat(val mimeType: String, val extension: String) {
    PNG("image/png", "png"),
    JPEG("image/jpeg", "jpg"),
    WEBP("image/webp", "webp"),
}

/**
 * Where an image came from. `writable` is true when the app may replace the file. `exif` is read on
 * opening, because the file can be gone by the time of saving.
 */
class ImageSource(
    val uri: Uri,
    val name: String,
    val mimeType: String?,
    val writable: Boolean,
    val exif: Map<String, String> = emptyMap(),
)

/** Formats the app cannot write, such as HEIC, become JPEG, or PNG when they have transparency. */
val EditorImage.format: ImageFormat
    get() = ImageFormat.entries.find { it.mimeType == source?.mimeType }
        ?: if (bitmap.hasAlpha()) ImageFormat.PNG else ImageFormat.JPEG

/** False when saving would replace the file with another format or with a smaller image. */
val EditorImage.canReplaceSource: Boolean
    get() = source != null && source.writable && source.mimeType == format.mimeType && bitmap.width == width && bitmap.height == height

val EditorImage.copyName: String
    get() = "${source?.name?.substringBeforeLast('.') ?: "image"}-edited.${format.extension}"

/** Encodes into a temporary file first, and puts the original back when writing over it fails. */
suspend fun saveImage(resolver: ContentResolver, cacheDir: File, image: EditorImage, target: Uri) = withContext(Dispatchers.IO) {
    val file = File.createTempFile("save", null, cacheDir)
    val backup = File.createTempFile("backup", null, cacheDir)
    try {
        val written = file.outputStream().use { image.document.flatten().bitmap.compress(image.format.encoder, QUALITY, it) }
        if (!written) throw IOException("The image could not be encoded")
        if (image.format == ImageFormat.JPEG && image.source != null) writeExif(image.source.exif, file)
        // A half-written photo is worse than a late cancel.
        withContext(NonCancellable) {
            val replaces = target == image.source?.uri
            if (replaces) resolver.open(target) { from -> backup.outputStream().use { from.copyTo(it) } }
            try {
                resolver.replace(target, file)
            } catch (e: IOException) {
                if (replaces) resolver.replace(target, backup)
                throw e
            }
        }
    } finally {
        file.delete()
        backup.delete()
    }
}

private fun ContentResolver.replace(target: Uri, content: File) {
    val out = openOutputStream(target, "wt") ?: throw IOException("The provider opened no file")
    out.use { to -> content.inputStream().use { it.copyTo(to) } }
}

@Suppress("DEPRECATION") // The only lossy WebP encoder before Android 11.
private val ImageFormat.encoder: Bitmap.CompressFormat
    get() = when (this) {
        ImageFormat.PNG -> Bitmap.CompressFormat.PNG
        ImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
        ImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
    }

/** The thumbnail is left out: it would still show what the edit removed. */
fun ExifInterface.keptTags(): Map<String, String> =
    EXIF_TAGS.mapNotNull { tag -> getAttribute(tag)?.let { tag to it } }.toMap()

private fun writeExif(tags: Map<String, String>, to: File) {
    val new = ExifInterface(to.path)
    for ((tag, value) in tags) new.setAttribute(tag, value)
    // The pixels are already upright.
    new.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
    new.saveAttributes()
}

private val EXIF_TAGS = listOf(
    ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
    ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
    "OffsetTime", "OffsetTimeOriginal", "OffsetTimeDigitized",
    ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, "LensMake", "LensModel",
    ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_IMAGE_DESCRIPTION,
    ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_MAX_APERTURE_VALUE,
    ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
    ExifInterface.TAG_EXPOSURE_PROGRAM, ExifInterface.TAG_EXPOSURE_MODE, ExifInterface.TAG_ISO_SPEED_RATINGS,
    ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
    ExifInterface.TAG_FLASH, ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_LIGHT_SOURCE,
    ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_SCENE_CAPTURE_TYPE, ExifInterface.TAG_SUBJECT_DISTANCE,
    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
    ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
    ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
    ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_PROCESSING_METHOD,
    ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
)
