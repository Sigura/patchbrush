package com.patchbrush.tv

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentUris
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Images.Media
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** `modified` tells an edited image from the one a thumbnail was made of. */
data class TvImage(val uri: Uri, val name: String, val modified: Long = 0)

data class TvFolder(val id: Long, val name: String, val cover: TvImage, val count: Int)

/** Newest images first, and folders in the order of their newest image. */
class TvHome(val recent: List<TvImage>, val folders: List<TvFolder>)

/** The images on the TV. */
interface TvLibrary {
    suspend fun home(): TvHome

    suspend fun images(folder: Long): List<TvImage>

    /** The images of the folder `uri` is in, or only `uri` when that is not known. */
    suspend fun folderOf(uri: Uri): List<TvImage>

    suspend fun thumbnail(image: TvImage): Bitmap?

    /** The system's question whether to delete the images. Null where the app has to ask and call [delete]. */
    fun deleteRequest(uris: List<Uri>): PendingIntent?

    suspend fun delete(uri: Uri): Boolean
}

@Composable
fun rememberMediaLibrary(): TvLibrary {
    val context = LocalContext.current
    return remember(context) { MediaLibrary(context.contentResolver) }
}

private const val RECENT = 12
private val THUMBNAIL = Size(480, 270)

class MediaLibrary(private val resolver: ContentResolver) : TvLibrary {
    private class Row(val image: TvImage, val folder: Long, val folderName: String)

    private suspend fun rows(folder: Long? = null): List<Row> = withContext(Dispatchers.IO) {
        val columns = arrayOf(Media._ID, Media.DISPLAY_NAME, Media.DATE_MODIFIED, Media.BUCKET_ID, Media.BUCKET_DISPLAY_NAME)
        // Saving changes the date of modification, which would move the image to another place.
        val order = "${Media.DATE_ADDED} DESC, ${Media._ID} DESC"
        val where = folder?.let { "${Media.BUCKET_ID} = ?" }
        resolver.query(Media.EXTERNAL_CONTENT_URI, columns, where, folder?.let { arrayOf(it.toString()) }, order)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val uri = ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                    add(Row(TvImage(uri, c.getString(1).orEmpty(), c.getLong(2)), c.getLong(3), c.getString(4).orEmpty()))
                }
            }
        }.orEmpty()
    }

    override suspend fun home(): TvHome {
        val rows = rows()
        val folders = rows.groupBy { it.folder }.map { (id, images) -> TvFolder(id, images[0].folderName, images[0].image, images.size) }
        return TvHome(rows.take(RECENT).map { it.image }, folders)
    }

    override suspend fun images(folder: Long) = rows(folder).map { it.image }

    override suspend fun folderOf(uri: Uri): List<TvImage> {
        val all = try {
            rows()
        } catch (_: SecurityException) {
            emptyList() // Another app sent the image, and the user has not allowed access to the others.
        }
        val folder = all.find { it.image.uri == uri }?.folder ?: return listOf(TvImage(uri, uri.lastPathSegment.orEmpty()))
        return all.filter { it.folder == folder }.map { it.image }
    }

    override suspend fun thumbnail(image: TvImage): Bitmap? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext oldThumbnail(ContentUris.parseId(image.uri))
        try {
            resolver.loadThumbnail(image.uri, THUMBNAIL, null)
        } catch (_: IOException) {
            null // A damaged file: the tile shows only its name.
        }
    }

    @Suppress("DEPRECATION") // The only way before Android 10.
    private fun oldThumbnail(id: Long): Bitmap? =
        MediaStore.Images.Thumbnails.getThumbnail(resolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)

    override fun deleteRequest(uris: List<Uri>): PendingIntent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) MediaStore.createDeleteRequest(resolver, uris) else null

    override suspend fun delete(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            resolver.delete(uri, null, null) > 0
        } catch (_: SecurityException) {
            false
        }
    }
}
