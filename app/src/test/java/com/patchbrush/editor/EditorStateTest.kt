package com.patchbrush.editor

import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.MainActivity
import com.patchbrush.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class EditorStateTest {
    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test
    fun viewAndImageSurviveRotation() {
        val canvas = CanvasState()
        val image = testImage(4000, 3000)
        canvas.resize(IntSize(1000, 2000))
        canvas.show(image)
        canvas.zoomBy(3f, 400f, 900f)
        val centre = canvas.toImage(500f, 1000f)
        val scale = canvas.view.scale

        canvas.resize(IntSize(2000, 1000))
        assertEquals(scale, canvas.view.scale, 0.0)
        assertEquals(centre.x, canvas.toImage(1000f, 500f).x, 1e-6)
        assertEquals(centre.y, canvas.toImage(1000f, 500f).y, 1e-6)
        assertTrue(canvas.image === image)
    }

    @Test
    fun aFittedImageStaysFittedWhenResized() {
        val canvas = CanvasState()
        canvas.resize(IntSize(1000, 2000))
        canvas.show(testImage(4000, 3000))
        assertEquals(0.25, canvas.view.scale, 0.0)
        canvas.resize(IntSize(2000, 1500))
        assertEquals(0.5, canvas.view.scale, 0.0)
    }

    @Test
    fun imageToolAndZoomSurviveProcessDeath() {
        val saved = SavedStateHandle()
        val first = testModel(saved = saved)
        first.open(Uri.parse("content://test/1"))
        waitFor("first load") { first.canvas.image != null }
        first.canvas.resize(IntSize(800, 600))
        first.canvas.zoomBy(2f, 100f, 100f)
        first.selectTool(Tool.CROP)

        val state: Bundle = saved.savedStateProvider().saveState()
        val opened = mutableListOf<Uri>()
        val second = testModel(saved = SavedStateHandle.createHandle(state, null), load = { opened.add(it); testImage() })
        second.canvas.resize(IntSize(800, 600))
        waitFor("second load") { second.canvas.image != null }
        assertEquals(listOf(Uri.parse("content://test/1")), opened)
        assertEquals(Tool.CROP, second.ui.value.tool)
        assertEquals(first.canvas.view, second.canvas.view)
    }

    @Test
    fun toolSettingsAreStored() = runBlocking {
        val store = testStore()
        assertEquals(ToolSettings(), store.load())
        val changed = ToolSettings(
            sizeScreen = 12f, sizeImage = 34f, sizeMode = SizeMode.IMAGE, hardness = 0.1f, opacity = 0.2f, flow = 0.3f,
            spacing = 0.4f, pressureSize = false, pressureFlow = true, wetness = 0.6f, mix = 0.7f, cloneMerged = true,
            color = 0xFF123456.toInt(), sampleSize = 5, tolerance = 99, cropRatio = CropRatio.R16_9, cropSnap = 64,
        )
        val model = testModel(store = store)
        waitFor("settings load") { runBlocking { store.load() } == ToolSettings() }
        shadowOf(Looper.getMainLooper()).idle()
        waitFor("settings saved") {
            model.changeSettings(changed)
            runBlocking { store.load() } == changed
        }
    }

    @Test
    fun screenSizedBrushesKeepTheirSizeAtAnyZoom() {
        val screen = ToolSettings(sizeScreen = 60f, sizeMode = SizeMode.SCREEN)
        assertEquals(60.0, screen.diameterInImage(0.25) * 0.25, 1e-9)
        assertEquals(60.0, screen.diameterInImage(8.0) * 8, 1e-9)
        val image = ToolSettings(sizeImage = 60f, sizeMode = SizeMode.IMAGE)
        assertEquals(60.0, image.diameterInImage(8.0), 0.0)
    }

    @Test
    fun anUnreadableImageShowsAMessage() {
        val model = testModel(load = { throw IOException("broken") })
        model.open(Uri.parse("content://test/broken"))
        waitFor("message") { model.ui.value.message == R.string.open_failed }
        assertNull(model.canvas.image)
    }

    @Test
    fun loaderReportsTheRealSizeAndDecodesWhatCanBeDrawn() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val file = File.createTempFile("large", ".png")
        val large = android.graphics.Bitmap.createBitmap(7000, 5000, android.graphics.Bitmap.Config.ARGB_8888)
        file.outputStream().use { large.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val image = loadImage(context.contentResolver, Uri.fromFile(file))
        assertEquals(7000 to 5000, image.width to image.height)
        assertTrue("${image.bitmap.width}x${image.bitmap.height}", image.bitmap.width.toLong() * image.bitmap.height <= 25_000_000)
    }

    @Test
    fun mainActivityStartsAndIsRecreated() {
        ActivityScenario.launch(MainActivity::class.java).use {
            it.recreate()
            it.onActivity { a -> assertTrue(!a.isFinishing) }
        }
    }
}
