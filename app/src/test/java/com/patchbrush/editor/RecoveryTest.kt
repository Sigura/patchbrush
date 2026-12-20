package com.patchbrush.editor

import android.graphics.ColorSpace
import android.graphics.Matrix
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.SavedStateHandle
import core.document.SizeLimit
import core.document.Turn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** A new [RecoveryStore] on the same folder stands for a new process. */
@RunWith(RobolectricTestRunner::class)
class RecoveryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val uri = Uri.parse("content://test/1")
    private val files get() = folder.root.listFiles().orEmpty().toList()

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun EditorViewModel.await(step: EditorViewModel.() -> Unit) {
        val document = canvas.image!!.document
        val mark = document.historyMark()
        step()
        waitFor("step") { document.historyMark() != mark && !ui.value.busy && ui.value.dirty }
    }

    private fun EditorViewModel.paint(x: Float, y: Float) = await {
        selectTool(Tool.BRUSH)
        down(x, y)
        up(x, y)
    }

    private fun EditorViewModel.start(): EditorViewModel {
        canvas.resize(IntSize(800, 600))
        waitFor("load") { canvas.image != null && !ui.value.busy }
        return this
    }

    private fun EditorViewModel.shown(): IntArray = canvas.image!!.document.flatten().toBitmap().run {
        IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
    }

    /** All that was asked to be written before is in the files after this. */
    private fun RecoveryStore.flush() = runBlocking { forget(Uri.parse("content://test/other")) }

    private fun recreated(saved: SavedStateHandle, store: RecoveryStore = RecoveryStore(folder.root), load: suspend (Uri) -> EditorImage = { testImage() }) =
        testModel(saved = SavedStateHandle.createHandle(saved.savedStateProvider().saveState(), null), load = load, recoveries = store)

    @Test
    fun unsavedEditsSurviveProcessDeath() {
        val saved = SavedStateHandle()
        val store = RecoveryStore(folder.root)
        val first = testModel(saved = saved, recoveries = store).apply { open(uri) }.start()
        first.paint(300f, 200f)
        first.await { turn(Turn.RIGHT) }
        first.paint(400f, 300f)
        first.paint(350f, 250f)
        first.await { undo() }
        store.flush()

        val second = recreated(saved).start()
        assertArrayEquals(first.shown(), second.shown())
        assertEquals(first.canvas.image!!.document.historyMark(), second.canvas.image!!.document.historyMark())
        assertTrue(second.ui.value.dirty)
        assertEquals(MessageAction.DISCARD, second.ui.value.message?.action)

        first.await { redo() }
        second.await { redo() }
        assertArrayEquals(first.shown(), second.shown())
        repeat(3) {
            first.await { undo() }
            second.await { undo() }
            assertArrayEquals(first.shown(), second.shown())
        }
    }

    @Test
    fun theDataIsGoneAfterASave() {
        val saved = SavedStateHandle()
        val store = RecoveryStore(folder.root)
        val first = testModel(saved = saved, recoveries = store).apply { open(uri) }.start()
        first.paint(300f, 200f)
        store.flush()
        assertEquals(1, files.size)
        first.save(uri)
        waitFor("save") { first.ui.value.savedTo != null && !first.ui.value.saving }
        store.flush()
        assertEquals(emptyList<File>(), files)

        first.paint(500f, 200f)
        store.flush()
        val second = recreated(saved).start()
        assertTrue(second.ui.value.dirty)
        assertArrayEquals(first.shown(), second.shown())
    }

    @Test
    fun anEditDuringASaveIsKept() {
        val saved = SavedStateHandle()
        val store = RecoveryStore(folder.root)
        val writing = CompletableDeferred<Unit>()
        val first = testModel(saved = saved, recoveries = store, write = { _, _ -> writing.await() }).apply { open(uri) }.start()
        first.paint(300f, 200f)
        first.save(uri)
        waitFor("rendering") { first.ui.value.saving && !first.ui.value.busy }
        first.paint(500f, 200f)
        writing.complete(Unit)
        waitFor("save") { !first.ui.value.saving }
        store.flush()

        val second = recreated(saved).start()
        assertTrue(second.ui.value.dirty)
        assertArrayEquals(first.shown(), second.shown())
        // One step back is what the file has.
        second.undo()
        waitFor("undo") { !second.ui.value.busy && !second.ui.value.dirty }
    }

    @Test
    fun discardingBringsTheFileBack() {
        val saved = SavedStateHandle()
        val store = RecoveryStore(folder.root)
        testModel(saved = saved, recoveries = store).apply { open(uri) }.start().paint(300f, 200f)
        store.flush()

        val next = RecoveryStore(folder.root)
        val second = recreated(saved, next).start()
        val restored = second.canvas.image
        second.discardRestored()
        waitFor("open") { second.canvas.image !== restored }
        assertFalse(second.ui.value.dirty)
        assertNull(second.ui.value.message)
        assertArrayEquals(testImage().pixels(), second.shown())
        next.flush()
        assertEquals(emptyList<File>(), files)
    }

    @Test
    fun aboveTheLimitOnlyTheResultIsKept() {
        // Below the size of the image, and reached by the steps.
        for (limit in listOf(1_000L, 400 * 300 * 4 + 5_000L)) {
            val saved = SavedStateHandle()
            val store = RecoveryStore(folder.root, limit)
            val first = testModel(saved = saved, recoveries = store).apply { open(uri) }.start()
            for (x in 200..600 step 50) first.paint(x.toFloat(), 200f)
            store.flush()
            assertTrue("${files.single().length()}", files.single().length() < 400 * 300 * 4 + 200)

            val second = recreated(saved, RecoveryStore(folder.root, limit)).start()
            assertArrayEquals(first.shown(), second.shown())
            assertFalse(second.ui.value.canUndo)
            assertTrue(second.ui.value.dirty)
            files.forEach { it.delete() }
        }
    }

    @Test
    fun anImageOfSeveralBitmapsComesBack() {
        val limits = ImageLimits(SizeLimit(side = 256, pixels = 256 * 256), pixels = 4_000_000)
        fun large(): EditorImage {
            val surface = limits.surfaces(ColorSpace.get(ColorSpace.Named.SRGB)).create(900, 700, opaque = true)
            surface.fillFrom(testImage(900, 700).bitmap, Matrix())
            return EditorImage(surface, 900, 700, null, limits)
        }
        for (limit in listOf(1_000L, 100_000_000L)) {
            val saved = SavedStateHandle()
            val store = RecoveryStore(folder.root, limit)
            val first = testModel(saved = saved, recoveries = store, load = { large() }).apply { open(uri) }.start()
            first.paint(300f, 200f)
            first.await { turn(Turn.LEFT) }
            store.flush()
            val second = recreated(saved, load = { large() }).start()
            assertTrue(second.canvas.image!!.document.active.surface.tiles.size > 1)
            assertArrayEquals(first.shown(), second.shown())
            files.forEach { it.delete() }
        }
    }

    @Test
    fun theDataGoesWhenTheImageIsGone() {
        val saved = SavedStateHandle()
        val store = RecoveryStore(folder.root)
        testModel(saved = saved, recoveries = store).apply { open(uri) }.start().paint(300f, 200f)
        store.flush()
        for ((error, left) in listOf(IOException() to 1, FileNotFoundException() to 0)) {
            val next = RecoveryStore(folder.root)
            val second = recreated(saved, next) { throw error }
            waitFor("message") { second.ui.value.message != null }
            next.flush()
            assertEquals(left, files.size)
        }
    }

    @Test
    fun twoWindowsWithOneImageKeepTheirChangesApart() {
        val store = RecoveryStore(folder.root)
        val windows = List(2) { testModel(recoveries = store).apply { open(uri) }.start() }
        windows[0].paint(300f, 200f)
        windows[1].paint(500f, 300f)
        store.flush()
        assertEquals(2, files.size)
        windows[0].close()
        store.flush()
        val next = testModel(recoveries = RecoveryStore(folder.root)).apply { open(uri) }.start()
        assertArrayEquals(windows[1].shown(), next.shown())
    }

    @Test
    fun anEditThatEndsAfterTheDiscardLeavesNoData() {
        val store = RecoveryStore(folder.root)
        val image = testImage()
        val recovery = runBlocking { store.open(uri).also { it.attach(image) } }
        image.document.turn(Turn.RIGHT)
        recovery.discard()
        recovery.start(image.document::flattened)
        store.flush()
        assertEquals(emptyList<File>(), files)
    }
}
