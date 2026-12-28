package com.patchbrush.desktop

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.patchbrush.editor.DesktopFile
import com.patchbrush.editor.RecoveryStore
import com.patchbrush.editor.ToolSettings
import com.patchbrush.editor.ToolSettingsStore
import core.IntRect
import core.document.PixelChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.IOException
import java.net.UnixDomainSocketAddress
import java.nio.channels.SocketChannel
import javax.imageio.ImageIO

class DesktopStoresTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun toolOptionsComeBackAfterARestart() = runBlocking {
        val file = folder.root.resolve("tool_settings.preferences_pb")
        val changed = ToolSettings(opacity = 0.3f, color = 0xFF112233.toInt(), recentColors = listOf(1, 2), quality = 70)
        // One DataStore per file and process: the first run's ends before the second starts.
        val firstRun = CoroutineScope(Dispatchers.IO + SupervisorJob())
        ToolSettingsStore(PreferenceDataStoreFactory.create(scope = firstRun) { file }, density = 1f).save(changed)
        firstRun.coroutineContext[Job]!!.cancelAndJoin()

        assertEquals(changed, ToolSettingsStore(PreferenceDataStoreFactory.create { file }, density = 1f).load())
    }

    @Test
    fun unsavedEditsComeBackWhenTheImageIsOpenedAgain() = runBlocking {
        val input = folder.newFile("in.png")
        ImageIO.write(BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB), "png", input)
        val uri = DesktopFile(input.path)
        val dir = folder.newFolder("unsaved")
        val first = loadImage(input)
        val store = RecoveryStore(dir)
        val work = store.open(uri)
        assertFalse(work.attach(first))
        first.document.edit(listOf(PixelChange(IntRect(10, 20, 4, 3), ByteArray(4 * 3 * 4) { 0x7F })))
        work.close()
        // Runs after the writes that are still queued.
        store.forget(DesktopFile(folder.root.resolve("other.png").path))

        val second = loadImage(input)
        assertTrue(RecoveryStore(dir).open(uri).attach(second))
        val whole = IntRect(0, 0, 300, 200)
        assertArrayEquals(first.document.layers[0].surface.read(whole), second.document.layers[0].surface.read(whole))
        assertEquals(first.document.historyMark(), second.document.historyMark())
    }

    @Test
    fun aLaterLaunchHandsItsFilesToTheRunningOne() {
        val socket = folder.root.resolve("run/instance.socket")
        val instance = claimInstance(folder.root, socket)!!
        handOver(socket, listOf("/pictures/a.png", "/pictures/b c.jpg"))
        assertEquals(listOf("/pictures/a.png", "/pictures/b c.jpg"), instance.nextPaths())
        handOver(socket, emptyList())
        assertEquals(emptyList<String>(), instance.nextPaths())
        // A launch that ends before it has sent everything opens nothing.
        SocketChannel.open(UnixDomainSocketAddress.of(socket.toPath())).close()
        assertThrows(IOException::class.java) { instance.nextPaths() }
    }

    @Test
    fun aLaunchWaitsForTheRunningOneToListen() {
        val socket = folder.root.resolve("run/instance.socket")
        val later = thread { handOver(socket, listOf("/pictures/a.png")) }
        Thread.sleep(300)
        val instance = claimInstance(folder.root, socket)!!
        assertEquals(listOf("/pictures/a.png"), instance.nextPaths())
        later.join()
    }

    @Test
    fun recentImagesAreNewestFirstWithoutDoublesOrMissingFiles() {
        val recent = RecentFiles(folder.root.resolve("state/recent_images.txt"))
        val a = folder.newFile("a.png")
        val b = folder.newFile("b.png")
        val gone = folder.newFile("gone.png")
        recent.add(a.path)
        recent.add(gone.path)
        recent.add(b.path)
        recent.add(a.path)
        gone.delete()
        assertEquals(listOf(a, b), recent.list())
        assertEquals(listOf(a, b), RecentFiles(folder.root.resolve("state/recent_images.txt")).list())
    }

    @Test
    fun theWindowPlaceComesBackAfterARestart() {
        val file = folder.root.resolve("state/window.properties")
        assertEquals(null, WindowPlaces(file).load())
        val place = WindowPlace(1000f, 700.5f, 40f, 60f, maximized = true)
        WindowPlaces(file).save(place)
        assertEquals(place, WindowPlaces(file).load())
        WindowPlaces(file).save(place.copy(x = null, y = null))
        assertEquals(place.copy(x = null, y = null), WindowPlaces(file).load())
    }

    @Test
    fun aCrashIsReportedOnceAtTheNextStart() {
        val pending = folder.root.resolve("data/crash_pending.txt")
        assertEquals(null, takeCrash(pending))
        writeCrash(pending, Thread.currentThread(), IllegalStateException("No tiles\nfor this layer"))
        assertEquals("java.lang.IllegalStateException: No tiles", takeCrash(pending))
        assertEquals(null, takeCrash(pending))
        val report = folder.root.resolve("data/last_crash.txt").readText()
        assertTrue(report, "Thread: ${Thread.currentThread().name}" in report)
        assertTrue(report, "at com.patchbrush.desktop.DesktopStoresTest.aCrashIsReportedOnceAtTheNextStart" in report)
    }
}
