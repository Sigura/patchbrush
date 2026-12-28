package com.patchbrush.desktop

import com.patchbrush.editor.DesktopFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class DesktopLibraryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var clock = 1_700_000_000_000L

    /** Each image is made a minute after the one before. */
    private fun image(path: String): File = folder.root.resolve(path).apply {
        parentFile.mkdirs()
        ImageIO.write(BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB), "png", this)
        clock += 60_000
        setLastModified(clock)
    }

    @Test
    fun foldersBelowThePicturesFolderAndOfRecentImagesAreListedNewestFirst() = runBlocking {
        image("Pictures/Trips/a.png")
        image("Pictures/Trips/b.png")
        image("Pictures/.hidden/c.png")
        File(folder.root, "Pictures/Trips/notes.txt").writeText("not an image")
        val camera = image("Pictures/2026/Camera/d.png")
        val elsewhere = image("Downloads/e.png")
        val library = DesktopLibrary(roots = { listOf(File(folder.root, "Pictures")) }, recent = { listOf(elsewhere) })
        val home = library.home()
        assertEquals(listOf("e.png", "d.png", "b.png", "a.png"), home.recent.map { it.name })
        assertEquals(listOf("Downloads" to 1, "Camera" to 1, "Trips" to 2), home.folders.map { it.name to it.count })
        assertEquals("d.png", home.folders[1].cover.name)
        assertEquals(listOf(DesktopFile(camera.path)), library.images(home.folders[1].id).map { it.uri })
    }

    @Test
    fun aReviewFindsItsFolderAndImagesAgainAfterARestart() = runBlocking {
        image("Pictures/Trips/a.png")
        image("Pictures/Trips/b.png")
        val first = DesktopLibrary(roots = { listOf(File(folder.root, "Pictures")) }, recent = { emptyList() })
        val trips = first.home().folders.single()
        val again = DesktopLibrary(roots = { listOf(File(folder.root, "Pictures")) }, recent = { emptyList() })
        assertEquals(first.images(trips.id), again.images(trips.id))
        assertEquals(listOf("b.png", "a.png"), again.images(trips.id).map { it.name })
    }

    @Test
    fun deletingRemovesTheFileForGood() = runBlocking {
        val a = image("Pictures/Trips/a.png")
        val library = DesktopLibrary(roots = { listOf(File(folder.root, "Pictures")) }, recent = { emptyList() })
        assertTrue(library.canDelete(DesktopFile(a.path)))
        assertTrue(library.delete(DesktopFile(a.path)))
        assertFalse(a.exists())
        assertFalse(library.delete(DesktopFile(a.path)))
        assertEquals(listOf("b.png"), listOf(image("Pictures/Trips/b.png")).let { library.folderOf(DesktopFile(it[0].path)) }.map { it.name })
    }

    @Test
    fun thePicturesFolderComesFromUserDirs() {
        val home = folder.newFolder("home")
        val config = folder.newFolder("config")
        assertEquals(File(home, "Pictures"), picturesFolder(config, home))
        File(config, "user-dirs.dirs").writeText("# written by xdg-user-dirs-update\nXDG_DESKTOP_DIR=\"\$HOME/Desktop\"\nXDG_PICTURES_DIR=\"\$HOME/Bilder\"\n")
        assertEquals(File(home, "Bilder"), picturesFolder(config, home))
    }
}
