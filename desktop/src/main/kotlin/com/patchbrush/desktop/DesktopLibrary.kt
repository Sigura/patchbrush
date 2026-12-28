package com.patchbrush.desktop

import androidx.compose.ui.graphics.ImageBitmap
import com.patchbrush.editor.DesktopFile
import com.patchbrush.editor.PlatformUri
import com.patchbrush.editor.imageMimeTypes
import com.patchbrush.editor.logWarning
import com.patchbrush.tv.TvFolder
import com.patchbrush.tv.TvHome
import com.patchbrush.tv.TvImage
import com.patchbrush.tv.TvLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

private const val RECENT = 12

/** Folders inside folders that are looked into, below a root. */
private const val DEPTH = 8

private const val THUMBNAIL = 480

/** The same for the same path, from one run to the next, as a review needs. */
internal fun stableId(file: File): Long = UUID.nameUUIDFromBytes(file.absolutePath.toByteArray()).mostSignificantBits

/** The images in `roots` and the folders below them, and in the folders of the images opened last. */
internal class DesktopLibrary(private val roots: () -> List<File>, private val recent: () -> List<File>) : TvLibrary {
    private class Found(val image: TvImage, val folder: File, val added: Long)

    /** The folders of the last look, by id, for [images]. */
    @Volatile
    private var folders = emptyMap<Long, File>()

    private fun File.isImage() = isFile && !name.startsWith('.') && extension.lowercase() in imageMimeTypes

    private fun found(file: File): Found? = try {
        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        val modified = attributes.lastModifiedTime().toMillis()
        // Saving changes the time of modification, which would move the image to another place. A copy that kept the
        // time of the original is older than the copy itself.
        Found(TvImage(DesktopFile(file.path), file.name, stableId(file), modified), file.parentFile, minOf(attributes.creationTime().toMillis(), modified))
    } catch (e: IOException) {
        logWarning("Cannot read ${file.name}", e)
        null
    }

    private fun imagesIn(folder: File): List<Found> =
        folder.listFiles()?.filter { it.isImage() }?.mapNotNull(::found)?.sortedWith(compareByDescending<Found> { it.added }.thenBy { it.image.name }).orEmpty()

    private fun foldersBelow(root: File, depth: Int, into: MutableSet<File>) {
        val children = root.listFiles() ?: return
        if (children.any { it.isImage() }) into += root
        if (depth == 0) return
        children.filter { it.isDirectory && !it.name.startsWith('.') && !Files.isSymbolicLink(it.toPath()) }.forEach { foldersBelow(it, depth - 1, into) }
    }

    override suspend fun home(): TvHome = withContext(Dispatchers.IO) {
        val all = linkedSetOf<File>()
        roots().forEach { foldersBelow(it.absoluteFile, DEPTH, all) }
        recent().mapNotNullTo(all) { it.absoluteFile.parentFile?.takeIf(File::isDirectory) }
        folders = all.associateBy(::stableId)
        val found = all.map(::imagesIn).filter { it.isNotEmpty() }
        val newest = found.flatten().sortedByDescending { it.added }
        TvHome(
            newest.take(RECENT).map { it.image },
            found.sortedByDescending { it[0].added }.map { TvFolder(stableId(it[0].folder), it[0].folder.name, it[0].image, it.size) },
        )
    }

    override suspend fun images(folder: Long): List<TvImage> = withContext(Dispatchers.IO) {
        // A review that goes on after a restart comes before the first look.
        if (folder !in folders) home()
        folders[folder]?.let(::imagesIn)?.map { it.image }.orEmpty()
    }

    override suspend fun folderOf(uri: PlatformUri): List<TvImage> = withContext(Dispatchers.IO) {
        val file = uri.file
        val all = file.absoluteFile.parentFile?.let(::imagesIn)?.map { it.image }.orEmpty()
        all.ifEmpty { listOf(TvImage(uri, file.name, stableId(file))) }
    }

    override suspend fun thumbnail(image: TvImage): ImageBitmap? = withContext(Dispatchers.IO) { thumbnail(image.uri.file, THUMBNAIL) }

    override fun canDelete(uri: PlatformUri): Boolean = uri.file.absoluteFile.parentFile?.canWrite() == true

    override suspend fun delete(uri: PlatformUri): Boolean = withContext(Dispatchers.IO) {
        // For good, as on Android: the screens ask first.
        try {
            Files.delete(uri.file.toPath())
            true
        } catch (e: IOException) {
            logWarning("Cannot delete ${uri.file.name}", e)
            false
        }
    }
}

/** The pictures folder of the user's desktop, from user-dirs.dirs, or ~/Pictures. */
internal fun picturesFolder(configFolder: File, home: File): File {
    val line = File(configFolder, "user-dirs.dirs").takeIf(File::isFile)?.readLines()?.firstOrNull { it.startsWith("XDG_PICTURES_DIR=") }
    val path = line?.substringAfter('=')?.trim()?.removeSurrounding("\"")?.replace("\$HOME", home.path)
    return path?.let(::File) ?: File(home, "Pictures")
}
