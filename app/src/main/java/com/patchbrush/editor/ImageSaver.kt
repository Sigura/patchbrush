package com.patchbrush.editor

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

enum class ImageFormat(val mimeType: String, val extension: String) {
    PNG("image/png", "png"),
    JPEG("image/jpeg", "jpg"),
    WEBP("image/webp", "webp"),
}

/**
 * Where an image came from. `writable` is true when the app may replace the file, `mayAsk` when
 * Android can ask the user to allow it. `exif` is read on opening, because the file can be gone by
 * the time of saving. Saving over the original writes to `target`, which differs from `uri` for a
 * Photo Picker item: the picker's copy is read-only, the gallery item behind it is not.
 */
class ImageSource(
    val uri: Uri,
    override val name: String,
    override val mimeType: String?,
    @Volatile override var writable: Boolean,
    val exif: Map<String, String> = emptyMap(),
    val mayAsk: Boolean = false,
    val target: Uri = uri,
) : ImageOrigin

/** Where the file of an image opened on Android is. */
val EditorImage.file: ImageSource? get() = source as ImageSource?

/** True for gallery items that [MediaStore.createWriteRequest] accepts. Photo Picker items are read-only. */
fun canRequestWrite(uri: Uri): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isGalleryItem(uri)

fun isGalleryItem(uri: Uri): Boolean = uri.authority == MediaStore.AUTHORITY && uri.pathSegments.firstOrNull()?.startsWith("picker") == false

/**
 * The gallery item a Photo Picker item on the device stands for, or `uri` itself. Android does not
 * document it, but the picker names local items `picker/<user>/<local provider>/media/<gallery id>`.
 * Cloud items have no gallery item.
 */
fun galleryItemOf(uri: Uri): Uri {
    val path = uri.pathSegments
    if (uri.authority != MediaStore.AUTHORITY || path.size != 5 || !path[0].startsWith("picker")) return uri
    if (path[2] != LOCAL_PICKER || path[3] != "media") return uri
    val id = path[4].toLongOrNull() ?: return uri
    return ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), id)
}

private const val LOCAL_PICKER = "com.android.providers.media.photopicker"

/** Formats the app cannot write, such as HEIC, become JPEG, or PNG when they have transparency. */
val EditorImage.format: ImageFormat
    get() = ImageFormat.entries.find { it.mimeType == source?.mimeType }
        ?: if (document.isOpaque) ImageFormat.JPEG else ImageFormat.PNG

private val EditorImage.keepsFormat: Boolean get() = !isReduced && source?.mimeType == format.mimeType

/** False when saving would replace the file with another format or with a smaller image. */
val EditorImage.canReplaceSource: Boolean get() = keepsFormat && source?.writable == true

/** Like [canReplaceSource], once the user has allowed it. */
val EditorImage.canAskToReplaceSource: Boolean get() = keepsFormat && file?.mayAsk == true

val EditorImage.copyName: String
    get() = "${source?.name?.substringBeforeLast('.') ?: "image"}-edited.${format.extension}"

/** An image ready for encoding, separate from the document, so editing can go on. */
class Rendering(val bitmap: Bitmap, val name: String, val format: ImageFormat, val quality: Int, val source: ImageSource?)

fun EditorImage.render(quality: Int): Rendering {
    val flat = document.flatten()
    // Encoders take one bitmap. Its size only limits drawing.
    val copy = if (document.layers.any { it.surface === flat } || flat.tiles.size > 1) flat.toBitmap() else flat.tiles[0].surface.bitmap
    // JPEG has no transparency and would show it as black.
    if (format == ImageFormat.JPEG && copy.hasAlpha()) Canvas(copy).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
    return Rendering(copy, copyName, format, quality, file)
}

private fun Rendering.encode(file: File) {
    val written = file.outputStream().use { bitmap.compress(format.encoder, quality, it) }
    if (!written) throw IOException("The image could not be encoded")
    val tags = source?.exif.orEmpty()
    // Before Android 11 only JPEG files can take tags.
    if (tags.isNotEmpty() && (format == ImageFormat.JPEG || Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)) writeExif(tags, file)
    val check = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, check)
    if (check.outWidth != bitmap.width || check.outHeight != bitmap.height) throw IOException("The encoded image is damaged")
}

/** Encodes into a temporary file first, and puts the original back when writing over it fails. Returns the size in bytes. */
suspend fun saveImage(resolver: ContentResolver, cacheDir: File, image: Rendering, target: Uri): Long = withContext(Dispatchers.IO) {
    val file = File.createTempFile("save", null, cacheDir)
    val backup = File.createTempFile("backup", null, cacheDir)
    try {
        image.encode(file)
        // A half-written photo is worse than a late cancel.
        withContext(NonCancellable) {
            val replaces = target == image.source?.target
            if (replaces) resolver.open(target) { from -> backup.outputStream().use { from.copyTo(it) } }
            try {
                resolver.replace(target, file)
            } catch (e: IOException) {
                if (replaces) resolver.replace(target, backup)
                throw e
            }
        }
        file.length()
    } finally {
        file.delete()
        backup.delete()
    }
}

private const val DAY_MS = 24 * 60 * 60 * 1000L

/** Folders of the cache that res/xml/shared_files.xml opens to other apps. */
const val SHARED_FOLDER = "shared"

/** Separate, because what is on the clipboard has to last until the next copy. */
const val CLIPBOARD_FOLDER = "clipboard"

/** Writes the image to a file other apps can read through [FileProvider], and deletes old files from the same folder. */
suspend fun shareImage(context: Context, image: Rendering, parent: String = SHARED_FOLDER): Uri = withContext(Dispatchers.IO) {
    val shared = File(context.cacheDir, parent)
    shared.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - DAY_MS }?.forEach { it.deleteRecursively() }
    // Another app can still be reading an earlier file of the same name.
    val folder = File(shared, UUID.randomUUID().toString()).apply { mkdirs() }
    val file = File(folder, image.name.replace('/', '_'))
    image.encode(file)
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)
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
