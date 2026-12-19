package com.patchbrush.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.media.ExifInterface
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.R
import core.IntRect
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
class SaveTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun Bitmap.raw() = ByteArray(width * height * 4).also { copyPixelsToBuffer(ByteBuffer.wrap(it)) }

    private fun write(name: String, format: Bitmap.CompressFormat): File =
        folder.newFile(name).also { file -> file.outputStream().use { testImage().bitmap.compress(format, 90, it) } }

    private fun load(file: File) = runBlocking { loadImage(app.contentResolver, Uri.fromFile(file), writable = true) }

    private fun save(image: EditorImage, file: File) = runBlocking { saveImage(app.contentResolver, app.cacheDir, image, Uri.fromFile(file)) }

    private fun EditorViewModel.heal() {
        selectTool(Tool.HEAL)
        down(200f, 150f)
        up(200f, 150f)
        waitFor("fill") { ui.value.dirty && !ui.value.busy }
    }

    private fun modelWith(image: EditorImage, write: suspend (EditorImage, Uri) -> Unit) =
        testModel(PatchMatchInpainter(), load = { image }, write = write).also {
            it.canvas.resize(IntSize(400, 300))
            it.open(Uri.parse("content://test/1"))
            waitFor("load") { it.canvas.image != null }
        }

    @Test
    fun editingAWideGamutPhotoChangesOnlyTheWrittenPixels() {
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val bitmap = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888, true, p3)
        val start = ByteArray(800) { if (it % 4 == 3) -1 else (it * 37).toByte() }
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(start))
        val surface = BitmapSurface(bitmap)
        val area = IntRect(5, 2, 4, 3)
        val old = surface.read(area)
        surface.write(area, ByteArray(48) { if (it % 4 == 1) 0 else -1 })
        val changed = bitmap.raw()
        for (i in changed.indices) {
            val inside = i / 4 % 20 in 5..8 && i / 80 in 2..4
            assertEquals("byte $i", if (!inside) start[i] else if (i % 4 == 1) 0.toByte() else (-1).toByte(), changed[i])
        }
        surface.write(area, old)
        assertArrayEquals(start, bitmap.raw())
    }

    @Test
    fun aPngSavedUneditedKeepsItsPixels() {
        val file = write("a.png", Bitmap.CompressFormat.PNG)
        val image = load(file)
        assertTrue(image.canReplaceSource)
        val copy = folder.newFile("copy.png")
        save(image, copy)
        assertArrayEquals(testImage().pixels(), load(copy).pixels())
        save(image, file)
        assertArrayEquals("over the original", testImage().pixels(), load(file).pixels())
    }

    @Test
    fun aJpegKeepsItsCameraDataAndIsStoredUpright() {
        val file = write("photo.jpg", Bitmap.CompressFormat.JPEG)
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_MODEL, "Test camera")
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:01:02 03:04:05")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "48/1,30/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "2/1,15/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val image = load(file)
        assertEquals(300 to 400, image.width to image.height)
        save(image, file)

        val exif = ExifInterface(file.path)
        assertEquals("Test camera", exif.getAttribute(ExifInterface.TAG_MODEL))
        assertEquals("2026:01:02 03:04:05", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        val position = FloatArray(2)
        assertTrue(exif.getLatLong(position))
        assertArrayEquals(floatArrayOf(48.5f, 2.25f), position, 1e-4f)
        assertEquals(ExifInterface.ORIENTATION_NORMAL, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        val again = load(file)
        assertEquals(300 to 400, again.width to again.height)
    }

    @Test
    fun aCopyCanBeSavedAfterTheOriginalIsGone() {
        val file = write("gone.jpg", Bitmap.CompressFormat.JPEG)
        val image = load(file)
        assertTrue(file.delete())
        val copy = folder.newFile("copy.jpg")
        save(image, copy)
        assertEquals(400, load(copy).width)
    }

    @Test
    fun aFailedWritePutsTheOriginalBack() {
        val uri = Uri.parse("content://test/original")
        val original = byteArrayOf(1, 2, 3, 4)
        var stored = original
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { stored.inputStream() }
        var opened = 0
        shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) {
            val fails = opened++ == 0
            stored = ByteArray(0)
            object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (fails) throw IOException("No space left")
                    super.write(b, off, len)
                    stored = toByteArray()
                }
            }
        }
        val image = EditorImage(testImage().bitmap, 400, 300, ImageSource(uri, "a.png", "image/png", writable = true))
        assertThrows(IOException::class.java) { runBlocking { saveImage(app.contentResolver, app.cacheDir, image, uri) } }
        assertEquals(2, opened)
        assertArrayEquals(original, stored)
    }

    @Test
    fun theOriginalIsReplacedOnlyWhenNothingElseIsLost() {
        fun image(mimeType: String, writable: Boolean = true, width: Int = 400) =
            EditorImage(testImage().bitmap, width, 300, ImageSource(Uri.parse("content://test/1"), "my.photo.x", mimeType, writable))
        assertTrue(image("image/jpeg").canReplaceSource)
        assertFalse("read-only", image("image/jpeg", writable = false).canReplaceSource)
        assertFalse("reduced to fit the device", image("image/jpeg", width = 800).canReplaceSource)
        assertFalse("not a format the app writes", image("image/heic").canReplaceSource)
        assertEquals("my.photo-edited.jpg", image("image/jpeg").copyName)
        assertEquals("my.photo-edited.png", image("image/heic").copyName)
    }

    @Test
    fun savingClearsTheUnsavedStateAndUndoBringsItBack() {
        val targets = mutableListOf<Uri>()
        val target = Uri.parse("content://test/copy")
        val image = testImage()
        val model = modelWith(image) { _, uri -> targets.add(uri) }
        val start = image.pixels()
        model.heal()
        val healed = image.pixels()
        model.save(target)
        waitFor("save") { !model.ui.value.busy }
        assertEquals(listOf(target), targets)
        assertFalse(model.ui.value.dirty)
        assertEquals(R.string.saved, model.ui.value.message?.text)

        model.undo()
        waitFor("undo") { !model.ui.value.busy }
        assertArrayEquals(start, image.pixels())
        assertTrue("the file has the healed image", model.ui.value.dirty)
        model.redo()
        waitFor("redo") { !model.ui.value.busy }
        assertArrayEquals(healed, image.pixels())
        assertFalse(model.ui.value.dirty)
    }

    @Test
    fun aFailedSaveKeepsTheChangesUnsaved() {
        for (error in listOf(IOException("full"), SecurityException("read-only"))) {
            val model = modelWith(testImage()) { _, _ -> throw error }
            model.heal()
            model.save(Uri.parse("content://test/copy"))
            waitFor("save") { !model.ui.value.busy }
            assertEquals(R.string.save_failed, model.ui.value.message?.text)
            assertTrue(model.ui.value.dirty)
        }
    }

    @Test
    fun anImageSentByAnotherAppWaitsWhileChangesAreUnsaved() {
        val image = testImage()
        val model = modelWith(image) { _, _ -> }
        model.heal()
        val sent = Uri.parse("content://test/2")
        model.offer(sent)
        assertEquals(sent, model.ui.value.offered)
        assertTrue(model.canvas.image === image)
        model.declineOffer()
        assertNull(model.ui.value.offered)
        assertTrue(model.ui.value.dirty)
    }

    @Test
    fun savingFirstOpensTheSentImageOnlyWhenTheSaveWorked() {
        val sent = Uri.parse("content://test/2")
        for (works in listOf(true, false)) {
            val opened = mutableListOf<Uri>()
            val model = testModel(
                PatchMatchInpainter(),
                load = { opened.add(it); testImage() },
                write = { _, _ -> if (!works) throw IOException("full") },
            )
            model.canvas.resize(IntSize(400, 300))
            model.open(Uri.parse("content://test/1"))
            waitFor("load") { model.canvas.image != null }
            val first = model.canvas.image
            model.heal()
            model.openAfterSave(sent)
            model.save(Uri.parse("content://test/copy"))
            waitFor("save") { !model.ui.value.busy && (!works || model.canvas.image !== first) }
            assertEquals(works, sent in opened)
            assertEquals(!works, model.ui.value.dirty)
        }
    }
}
