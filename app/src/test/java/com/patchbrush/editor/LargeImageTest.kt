package com.patchbrush.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as NativeCanvas
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import core.IntRect
import core.LRect
import core.document.SizeLimit
import core.document.Turn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/** Images of more than one bitmap, with the limit of a bitmap lowered to 512 px. */
@RunWith(RobolectricTestRunner::class)
class LargeImageTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val small = SizeLimit(side = 512, pixels = 512 * 512)
    private val tiles = ImageLimits(small, pixels = 4_000_000)

    private fun photo(name: String, w: Int = 2000, h: Int = 1500): File {
        val pixels = IntArray(w * h) {
            val x = it % w
            val y = it / w
            Color.rgb(x * 255 / w, y * 255 / h, (x / 8 + y / 8) % 2 * 60 + 80)
        }
        val format = if (name.endsWith(".png")) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        return folder.newFile(name).also { file ->
            file.outputStream().use { Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888).compress(format, 95, it) }
        }
    }

    private fun load(file: File, limits: ImageLimits) =
        runBlocking { loadImage(app.contentResolver, Uri.fromFile(file), writable = true, limits = limits) }

    private fun ImageSurface.all() = read(IntRect(0, 0, width, height))

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private val settings = ToolSettings(sizeMode = SizeMode.IMAGE, sizeImage = 40f, color = Color.RED, pickOnSelect = false)

    private fun modelOf(file: File, limits: ImageLimits) = testModel(
        PatchMatchInpainter(),
        store = testStore().also { runBlocking { it.save(settings) } },
        load = { load(file, limits) },
        write = { image, uri -> saveImage(app.contentResolver, app.cacheDir, image, uri) },
    ).also {
        it.canvas.resize(IntSize(2000, 1500))
        it.open(Uri.fromFile(file))
        waitFor("open") { it.canvas.image != null }
        waitFor("stored settings") { it.ui.value.settings == settings }
    }

    private fun EditorViewModel.step(what: String, action: EditorViewModel.() -> Unit) {
        val document = canvas.image!!.document
        val mark = document.historyMark()
        action()
        // While busy, another thread changes the history.
        waitFor(what) { !ui.value.busy && document.historyMark() != mark }
    }

    private fun EditorViewModel.drag(tool: Tool) = step(tool.name) {
        selectTool(tool)
        down(440f, 490f)
        move(520f, 515f)
        move(590f, 540f)
        up(590f, 540f)
    }

    /** Does the same to the photo in tiles and in one bitmap, and compares all pixels. */
    private fun sameInTiles(vararg steps: Pair<String, EditorViewModel.() -> Unit>) {
        val file = photo("photo.png")
        val tiled = modelOf(file, tiles)
        val single = modelOf(file, ImageLimits())
        assertTrue(tiled.canvas.image!!.document.active.surface.tiles.size > 1)
        assertEquals(1, single.canvas.image!!.document.active.surface.tiles.size)
        for ((what, action) in steps) {
            for (model in listOf(tiled, single)) model.step(what, action)
            val (a, b) = listOf(tiled, single).map { it.canvas.image!!.document }
            assertEquals(what, b.width to b.height, a.width to a.height)
            assertArrayEquals(what, b.flatten().all(), a.flatten().all())
        }
    }

    @Test
    fun opensAtFullSizeWithTheSamePixels() {
        val file = photo("photo.png")
        val image = load(file, tiles)
        assertFalse(image.isReduced)
        assertEquals(2000 to 1500, image.document.width to image.document.height)
        val surface = image.document.active.surface
        assertTrue(surface.tiles.all { small.allows(it.area.w, it.area.h) })
        assertArrayEquals(load(file, ImageLimits()).document.active.surface.all(), surface.all())
    }

    @Test
    fun appliesEveryExifOrientation() {
        val file = photo("turned.jpg", 900, 700)
        for (orientation in 1..8) {
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, "$orientation")
                saveAttributes()
            }
            val single = load(file, ImageLimits()).document
            val tiled = load(file, tiles).document
            assertEquals("$orientation", single.width to single.height, tiled.width to tiled.height)
            assertArrayEquals("$orientation", single.active.surface.all(), tiled.active.surface.all())
            assertTrue("photos are opaque", tiled.active.surface.isOpaque)
        }
    }

    @Test
    fun aboveTheBudgetTheImageIsReducedOnlyAsFarAsNeeded() {
        val image = load(photo("photo.png"), ImageLimits(small, pixels = 2_000_000))
        assertTrue(image.isReduced)
        assertFalse(image.canReplaceSource)
        assertEquals(1000 to 750, image.document.width to image.document.height)
        assertTrue(image.document.active.surface.tiles.all { small.allows(it.area.w, it.area.h) })
        assertEquals(2000 to 1500, image.width to image.height)
    }

    @Test
    fun theBudgetFollowsDeviceMemoryAndHeap() {
        val gb = 1_000_000_000L
        assertEquals(100_000_000, memoryPixels(6 * gb, gb))
        assertEquals(64_000_000, memoryPixels(12 * gb, 256_000_000))
        assertEquals("never below one bitmap", MAX_PIXELS, memoryPixels(gb, 64_000_000))
    }

    @Test
    fun strokesAndFillsAcrossTilesMatchOneBitmap() = sameInTiles(
        "stroke" to { drag(Tool.BRUSH) },
        "fill" to { drag(Tool.HEAL) },
        "undo" to { undo() },
    )

    @Test
    fun cropTurnAndUndoMatchOneBitmap() = sameInTiles(
        "crop" to {
            selectTool(Tool.CROP)
            canvas.crop = LRect(100.0, 60.0, 1500.0, 1200.0)
            applyCrop()
        },
        "turn" to { turn(Turn.RIGHT) },
        "undo turn" to { undo() },
        "undo crop" to { undo() },
    )

    @Test
    fun theWandSelectsTheSameAcrossTiles() {
        val file = photo("photo.png")
        val (a, b) = listOf(tiles, ImageLimits()).map { WandShape(core.Point(700.0, 700.0), 80).mask(load(file, it)) }
        assertTrue(a.sum() > 1000)
        assertArrayEquals(b, a)
    }

    @Test
    fun saveOverwritesTheSourceAtFullSize() {
        val file = photo("photo.png")
        val model = modelOf(file, tiles)
        model.drag(Tool.BRUSH)
        model.requestSave()
        waitFor("save") { model.ui.value.savedTo != null }
        assertEquals(Uri.fromFile(file), model.ui.value.savedTo)
        val stored = BitmapFactory.decodeFile(file.path)
        assertEquals(2000 to 1500, stored.width to stored.height)
        assertEquals(Color.RED, stored.getPixel(512, 512))
        assertArrayEquals(model.canvas.image!!.document.flatten().all(), load(file, ImageLimits()).document.active.surface.all())
    }

    private fun drawn(surface: ImageSurface, scale: Float, shift: Float): Bitmap {
        val out = Bitmap.createBitmap(700, 500, Bitmap.Config.ARGB_8888)
        out.eraseColor(Color.RED)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(NativeCanvas(out)), Size(700f, 500f)) {
            withTransform({ translate(shift, shift); scale(scale, scale, Offset.Zero) }) { drawSurface(surface, scale) }
        }
        return out
    }

    @Test
    fun tilesAreDrawnWithoutGapsAtAnyZoom() {
        val surface = tiles.surfaces(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)).create(2000, 1500)
        surface.tiles.forEach { it.surface.bitmap.eraseColor(Color.BLUE) }
        surface.reduce()
        assertTrue(surface.tiles.all { (it.surface as BitmapSurface).reduced.isNotEmpty() })
        for (scale in listOf(0.061f, 0.13f, 0.37f, 0.5f, 0.77f, 1f, 1.9f)) {
            val out = drawn(surface, scale, shift = 0.4f)
            val w = minOf(700, (2000 * scale).toInt())
            val h = minOf(500, (1500 * scale).toInt())
            for (y in 1 until h) for (x in 1 until w) assertEquals("$x, $y at $scale", Color.BLUE, out.getPixel(x, y))
        }
    }

    @Test
    fun theReducedPictureShowsLaterChanges() {
        val surface = load(photo("photo.png"), tiles).document.active.surface
        val area = IntRect(400, 400, 300, 300)
        val red = surface.components(Color.RED)
        surface.write(area, ByteArray(area.w * area.h * 4) { if (it % 4 == 3) -1 else red[it % 4].toByte() })
        val out = drawn(surface, 0.2f, shift = 0f)
        for (y in 82..138) for (x in 82..138) assertEquals("$x, $y", Color.RED, out.getPixel(x, y))
        assertTrue(Color.red(out.getPixel(70, 70)) < 100)
        // The same as if the reduced bitmaps were made after the change.
        val fresh = tiles.surfaces(surface.colorSpace).create(2000, 1500).also { it.write(IntRect(0, 0, 2000, 1500), surface.all()); it.reduce() }
        for (scale in listOf(0.2f, 0.07f)) assertTrue("$scale", drawn(fresh, scale, 0f).sameAs(drawn(surface, scale, 0f)))
    }
}
