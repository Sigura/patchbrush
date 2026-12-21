package com.patchbrush.editor

import android.content.ContentResolver
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import core.layer.sampleSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException

class RecentImage(val uri: Uri, val name: String)

/**
 * The images last opened from the Photo Picker or Files. Patchbrush keeps the access the picker gave, so it needs no
 * permission to read them, and gives it back when an image drops off the list.
 */
class RecentImages(private val data: DataStore<Preferences>, private val resolver: ContentResolver) {
    private fun Preferences.uris(): List<Uri> = this[KEY]?.split('\n')?.filter { it.isNotEmpty() }?.map(Uri::parse).orEmpty()

    /** Reads and writes in one step, so that two changes at once cannot undo each other. */
    private suspend fun change(change: (List<Uri>) -> List<Uri>) {
        var dropped = emptyList<Uri>()
        data.edit {
            val before = it.uris()
            val after = change(before)
            dropped = before.filter { uri -> uri !in after }
            it[KEY] = after.joinToString("\n")
        }
        dropped.forEach(::release)
    }

    private fun release(uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // The access had already ended.
        }
    }

    /** Leaves out an image whose access cannot be kept, such as one that another app sent. */
    suspend fun add(uri: Uri) {
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            return
        }
        change { uris -> (listOf(uri) + uris.filter { it != uri }).take(COUNT) }
    }

    /** The images that can still be read, newest first. Those that cannot are taken off the list. */
    suspend fun list(): List<RecentImage> = withContext(Dispatchers.IO) {
        val all = data.data.first().uris()
        val readable = all.mapNotNull { uri -> displayNameOrNull(uri)?.let { RecentImage(uri, it) } }
        val unreadable = all.filter { uri -> readable.none { it.uri == uri } }
        if (unreadable.isNotEmpty()) change { uris -> uris - unreadable.toSet() }
        readable
    }

    private fun displayNameOrNull(uri: Uri): String? = try {
        resolver.openFileDescriptor(uri, "r")?.let { it.close(); displayName(resolver, uri) }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    suspend fun thumbnail(uri: Uri, size: Int): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return@withContext resolver.loadThumbnail(uri, Size(size, size), null)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            options.inSampleSize = sampleSize(options.outWidth, options.outHeight, size, size.toLong() * size)
            options.inJustDecodeBounds = false
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private companion object {
        const val COUNT = 8
        val KEY = stringPreferencesKey("recent_images")
    }
}
