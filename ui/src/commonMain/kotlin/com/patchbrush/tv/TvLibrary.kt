package com.patchbrush.tv

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import com.patchbrush.editor.PlatformUri

/** `id` stays the same between runs, for a review. `modified` tells an edited image from the one a thumbnail was made of. */
data class TvImage(val uri: PlatformUri, val name: String, val id: Long, val modified: Long = 0)

data class TvFolder(val id: Long, val name: String, val cover: TvImage, val count: Int)

/** Newest images first, and folders in the order of their newest image. */
class TvHome(val recent: List<TvImage>, val folders: List<TvFolder>)

/** The images on the device. */
interface TvLibrary {
    suspend fun home(): TvHome

    suspend fun images(folder: Long): List<TvImage>

    /** The images of the folder `uri` is in, or only `uri` when that is not known. */
    suspend fun folderOf(uri: PlatformUri): List<TvImage>

    suspend fun thumbnail(image: TvImage): ImageBitmap?

    fun canDelete(uri: PlatformUri): Boolean

    suspend fun delete(uri: PlatformUri): Boolean
}

/** The system's own question before images are deleted. */
fun interface SystemDelete {
    /** False where the system does not ask: the app asks and calls [TvLibrary.delete]. `onDeleted` follows a yes. */
    fun ask(uris: List<PlatformUri>, onDeleted: () -> Unit): Boolean
}

/** What the folder screens do the platform's own way. */
class TvPlatform(
    val systemDelete: SystemDelete = SystemDelete { _, _ -> false },
    /** Shows the images once the app may read them. `visits` grows each time the screen comes back, so the lists are read again. */
    val access: @Composable (safeArea: PaddingValues, content: @Composable (visits: Int) -> Unit) -> Unit = { _, content -> content(0) },
)
