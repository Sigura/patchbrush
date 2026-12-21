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
import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import core.inpaint.NotEnoughSurroundingsException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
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
        val store = testStore(pickOnSelect = true)
        assertEquals(ToolSettings(), store.load())
        val changed = ToolSettings(
            sizeScreen = 12f, sizeImage = 34f, sizeMode = SizeMode.IMAGE, hardness = 0.1f, opacity = 0.2f, flow = 0.3f,
            spacing = 0.4f, pressureSize = false, pressureFlow = true, wetness = 0.6f, mix = 0.7f, cloneMerged = true,
            color = 0xFF123456.toInt(), recentColors = listOf(0xFF123456.toInt(), -1), sampleSize = 5, tolerance = 99, cropRatio = CropRatio.R16_9, cropSnap = 64,
            searchArea = SearchArea.WIDE, patchRadius = 7, healStrength = 0.65f, autoApply = false, showMask = false,
            quality = 70, hdrNoticeSeen = true, moreOptions = true, pickOnSelect = false, replaceOriginal = false,
            railOrder = ToolSettings().withRailItemMoved(RailItem.HEAL, 1).railOrder, railHidden = setOf(RailItem.WET, RailItem.PAN),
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
    fun railButtonsSwapWithTheirNeighbourAndStayPutAtTheEnds() {
        val s = ToolSettings()
        assertEquals(listOf(RailItem.BRUSH, RailItem.HEAL, RailItem.LINE), s.withRailItemMoved(RailItem.HEAL, 1).railOrder.take(3))
        assertEquals(s, s.withRailItemMoved(RailItem.HEAL, -1))
        assertEquals(s, s.withRailItemMoved(RailItem.PAN, 1))
        assertEquals(setOf(RailItem.CLONE), s.withRailItemShown(RailItem.CLONE, false).railHidden)
        assertEquals(s, s.withRailItemShown(RailItem.CLONE, false).withRailItemShown(RailItem.CLONE, true))
    }

    @Test
    fun screenSizedBrushesKeepTheirSizeAtAnyZoom() {
        val screen = ToolSettings(sizeScreen = 60f, sizeMode = SizeMode.SCREEN)
        assertEquals(60.0, screen.diameterInImage(0.25, 1f, null) * 0.25, 1e-9)
        assertEquals(60.0, screen.diameterInImage(8.0, 1f, null) * 8, 1e-9)
        assertEquals(180.0, screen.diameterInImage(8.0, 3f, null) * 8, 1e-9)
        val image = ToolSettings(sizeImage = 40f, sizeMode = SizeMode.IMAGE)
        assertEquals(40.0, image.diameterInImage(8.0, 3f, testImage()), 0.0)
    }

    @Test
    fun imageSizedBrushesReachATenthOfTheShorterSideAndAtLeast50Px() {
        val s = ToolSettings(sizeImage = 400f, sizeMode = SizeMode.IMAGE)
        assertEquals(1f..150f, s.sizes(testImage(2000, 1500)))
        assertEquals(1f..50f, s.sizes(testImage(640, 480)))
        assertEquals("a size from a larger image is the largest this one allows", 50.0, s.diameterInImage(1.0, 1f, testImage(640, 480)), 0.0)
        assertEquals(1f..200f, s.copy(sizeMode = SizeMode.SCREEN).sizes(testImage(640, 480)))
    }

    @Test
    fun theSizeSliderReachesEveryWholeSizeAtTheSmallEnd() {
        for (size in 1..300) assertEquals(size.toFloat(), sliderToSize(sizeToSlider(size.toFloat())))
        val range = sizeSliderRange(1f..300f)
        val half = sliderToSize((range.start + range.endInclusive) / 2)
        assertEquals("half the slider is below 18 px", 17f, half)
    }

    @Test
    fun anUnreadableImageShowsAMessage() {
        val model = testModel(load = { throw IOException("broken") })
        model.open(Uri.parse("content://test/broken"))
        waitFor("message") { model.ui.value.message?.text == R.string.open_failed }
        assertNull(model.canvas.image)
    }

    private fun EditorViewModel.healAt(x: Float, y: Float) {
        selectTool(Tool.HEAL)
        down(x, y)
        up(x, y)
    }

    @Test
    fun aFillOfAnImageThatChangedMeanwhileIsDropped() {
        val release = CompletableDeferred<Unit>()
        val inpainter = CountingInpainter(object : Inpainter {
            override suspend fun fill(
                rgba: ByteArray, w: Int, h: Int, hole: ByteArray, opts: InpaintOptions, progress: (Float) -> Unit,
            ): ByteArray {
                release.await()
                return ByteArray(rgba.size)
            }
        })
        val model = testModel(inpainter)
        val first = testImage()
        val second = testImage()
        val pixels = first.pixels()
        model.canvas.resize(IntSize(400, 300))
        model.canvas.show(first)
        model.healAt(200f, 150f)
        waitFor("fill start") { inpainter.calls == 1 }

        model.canvas.show(second)
        release.complete(Unit)
        waitFor("fill end") { !model.ui.value.busy }
        assertEquals(R.string.fill_outdated, model.ui.value.message?.text)
        assertArrayEquals(pixels, first.pixels())
        assertArrayEquals(pixels, second.pixels())
        assertFalse(model.ui.value.canUndo)
        assertFalse(model.ui.value.dirty)
    }

    @Test
    fun aFailedFillShowsWhyAndLeavesTheImageAlone() {
        for ((error, text) in listOf(
            NotEnoughSurroundingsException() to R.string.fill_no_surroundings,
            OutOfMemoryError() to R.string.fill_out_of_memory,
        )) {
            val model = testModel(object : Inpainter {
                override suspend fun fill(
                    rgba: ByteArray, w: Int, h: Int, hole: ByteArray, opts: InpaintOptions, progress: (Float) -> Unit,
                ): ByteArray = throw error
            })
            val image = testImage()
            val pixels = image.pixels()
            model.canvas.resize(IntSize(400, 300))
            model.canvas.show(image)
            model.healAt(200f, 150f)
            waitFor("message") { model.ui.value.message?.text == text }
            waitFor("idle") { !model.ui.value.busy }
            assertArrayEquals(pixels, image.pixels())
            assertTrue(model.canvas.mask.isEmpty())
        }
    }

    @Test
    fun cancellingAnAutomaticFillKeepsStrokesCollectedBefore() {
        val inpainter = CountingInpainter()
        val model = testModel(inpainter)
        model.canvas.resize(IntSize(400, 300))
        model.canvas.show(testImage())
        model.changeSettings(ToolSettings(autoApply = false))
        model.healAt(60f, 60f)
        val collected = model.canvas.mask.toList()
        model.changeSettings(ToolSettings(autoApply = true))
        model.healAt(300f, 200f)
        waitFor("fill start") { inpainter.calls == 1 }
        model.cancelFill()
        waitFor("fill end") { !model.ui.value.busy }
        assertEquals(collected, model.canvas.mask.toList())
    }

    @Test
    fun aNewRectangleReplacesTheOldSelectionAtOnce() {
        val model = testModel()
        model.canvas.resize(IntSize(400, 300))
        model.canvas.show(testImage())
        model.selectTool(Tool.RECTANGLE)
        model.down(10f, 10f)
        model.up(50f, 50f)
        waitFor("selection") { model.ui.value.selectionPresent }
        val old = model.canvas.selection
        model.down(100f, 100f)
        model.up(200f, 200f)
        // The new one can be ready already.
        assertNotSame(old, model.canvas.selection)
        waitFor("new selection") { model.ui.value.selectionPresent }
        assertEquals(0, model.canvas.selection!!.mask[20 * 400 + 20].toInt())
        assertEquals(1, model.canvas.selection!!.mask[150 * 400 + 150].toInt())
    }

    @Test
    fun loaderReportsTheRealSizeAndDecodesWhatCanBeDrawn() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val file = File.createTempFile("large", ".png")
        val large = android.graphics.Bitmap.createBitmap(7000, 5000, android.graphics.Bitmap.Config.ARGB_8888)
        file.outputStream().use { large.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val image = loadImage(context.contentResolver, Uri.fromFile(file))
        assertEquals(7000 to 5000, image.width to image.height)
        assertTrue("fills write into the bitmap", image.bitmap.isMutable)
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
