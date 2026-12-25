package com.patchbrush.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.R
import core.IntRect
import kotlinx.coroutines.CompletableDeferred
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
import kotlin.math.abs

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

    private fun save(image: EditorImage, file: File) = runBlocking { saveImage(app.contentResolver, app.cacheDir, image.render(95), Uri.fromFile(file)) }

    private fun EditorViewModel.heal() {
        selectTool(Tool.HEAL)
        down(200f, 150f)
        up(200f, 150f)
        waitFor("fill") { ui.value.dirty && !ui.value.busy }
    }

    private fun modelWith(image: EditorImage, write: suspend (Rendering, Uri) -> Unit) =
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
        assertThrows(IOException::class.java) { runBlocking { saveImage(app.contentResolver, app.cacheDir, image.render(95), uri) } }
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
        waitFor("save") { !model.ui.value.saving }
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
            waitFor("save") { !model.ui.value.saving }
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
            waitFor("save") { !model.ui.value.saving && (!works || model.canvas.image !== first) }
            assertEquals(works, sent in opened)
            assertEquals(!works, model.ui.value.dirty)
        }
    }

    /** Smooth colours: JPEG and WebP blur hard colour edges at any quality. */
    private fun gradient(colorSpace: ColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)): Bitmap {
        val bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888, false, colorSpace)
        val raw = ByteArray(160 * 120 * 4) {
            val x = it / 4 % 160
            val y = it / 4 / 160
            when (it % 4) { 0 -> 40 + x; 1 -> 60 + y; 2 -> 220 - x; else -> 255 }.toByte()
        }
        return bitmap.apply { copyPixelsFromBuffer(ByteBuffer.wrap(raw)) }
    }

    private fun roundTrip(bitmap: Bitmap, mimeType: String): EditorImage {
        val source = ImageSource(Uri.parse("content://test/1"), "a", mimeType, writable = false)
        val file = folder.newFile()
        save(EditorImage(bitmap, bitmap.width, bitmap.height, source), file)
        return load(file)
    }

    @Test
    fun jpegAndWebpStayWithinEightLevelsAndTwoOnAverage() {
        for (type in listOf("image/jpeg", "image/webp")) {
            val start = gradient()
            val saved = roundTrip(start, type)
            assertEquals(type, saved.source?.mimeType)
            val difference = start.raw().zip(saved.bitmap.raw()) { a, b -> abs((a.toInt() and 255) - (b.toInt() and 255)) }
            assertTrue("$type: worst ${difference.max()}", difference.max() <= 8)
            assertTrue("$type: average ${difference.average()}", difference.average() <= 2)
        }
    }

    @Test
    fun aDisplayP3ImageKeepsItsColourSpaceAndValues() {
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        for (type in listOf("image/png", "image/jpeg", "image/webp")) {
            val start = gradient(p3)
            val saved = roundTrip(start, type).bitmap
            assertEquals(type, p3, saved.colorSpace)
            if (type == "image/png") assertArrayEquals(start.raw(), saved.raw())
        }
    }

    @Test
    fun transparentPixelsBecomeWhiteInAJpeg() {
        val clear = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        assertEquals(0xFFFFFFFF.toInt(), roundTrip(clear, "image/jpeg").bitmap.getPixel(8, 8))
    }

    @Test
    fun aRotatedPhotoIsSavedUpright() {
        val file = folder.newFile("rotated.jpg")
        val bitmap = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, 32f, 32f, Paint().apply { color = Color.RED })
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        save(load(file), file)
        val stored = BitmapFactory.decodeFile(file.path)
        assertEquals(32 to 64, stored.width to stored.height)
        assertTrue("the left half is on top", Color.red(stored.getPixel(16, 8)) > 200)
        assertTrue(Color.blue(stored.getPixel(16, 56)) > 200)
    }

    @Test
    fun aWebpKeepsItsDateAndItsPixels() {
        val source = ImageSource(Uri.parse("content://test/1"), "a", "image/webp", false, mapOf(ExifInterface.TAG_DATETIME_ORIGINAL to "2026:01:02 03:04:05"))
        val file = folder.newFile("a.webp")
        save(EditorImage(gradient(), 160, 120, source), file)
        assertEquals("2026:01:02 03:04:05", ExifInterface(file.path).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals(160, load(file).width)
    }

    private fun imageFrom(
        writable: Boolean = false, mayAsk: Boolean = false, width: Int = 400, uri: String = "content://test/1",
    ) = EditorImage(testImage().bitmap, width, width * 3 / 4, ImageSource(Uri.parse(uri), "a.png", "image/png", writable, mayAsk = mayAsk))

    @Test
    fun saveOverwritesAsksForAccessOrGoesToANewFile() {
        val targets = mutableListOf<Uri>()
        fun requested(image: EditorImage) = modelWith(image) { _, uri -> targets.add(uri) }.apply { requestSave() }
        val original = Uri.parse("content://test/1")

        val writable = requested(imageFrom(writable = true))
        waitFor("save") { !writable.ui.value.saving }
        assertEquals(listOf(original), targets)
        assertEquals(original, writable.ui.value.savedTo)

        val gallery = requested(imageFrom(mayAsk = true))
        assertEquals(SaveStep.ASK_ACCESS, gallery.ui.value.saveStep)
        assertEquals(1, targets.size)
        gallery.accessGranted()
        waitFor("save") { !gallery.ui.value.saving }
        assertEquals(listOf(original, original), targets)

        assertEquals(SaveStep.CHOOSE_FILE, requested(imageFrom()).ui.value.saveStep)
        assertEquals(2, targets.size)
    }

    @Test
    fun aPickedPhotoIsSavedOverItsGalleryItemOnceAllowed() {
        val picked = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/12")
        val gallery = Uri.parse("content://media/external/images/media/12")
        val targets = mutableListOf<Uri>()
        val image = EditorImage(testImage().bitmap, 400, 300, ImageSource(picked, "a.png", "image/png", false, mayAsk = true, target = gallery))
        val model = modelWith(image) { _, uri -> targets.add(uri) }
        model.requestSave()
        assertEquals(SaveStep.ASK_ACCESS, model.ui.value.saveStep)
        model.accessGranted()
        waitFor("save") { !model.ui.value.saving }
        assertEquals(listOf(gallery), targets)
    }

    @Test
    fun pickerItemsOnTheDeviceLeadToTheirGalleryItem() {
        assertEquals(
            Uri.parse("content://media/external/images/media/12"),
            galleryItemOf(Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/12")),
        )
        assertEquals(
            Uri.parse("content://media/external/images/media/34"),
            galleryItemOf(Uri.parse("content://media/picker_get_content/0/com.android.providers.media.photopicker/media/34")),
        )
        val cloud = Uri.parse("content://media/picker/0/com.google.android.apps.photos.cloudpicker/media/abc")
        assertEquals(cloud, galleryItemOf(cloud))
        val document = Uri.parse("content://com.android.providers.media.documents/document/image%3A12")
        assertEquals(document, galleryItemOf(document))
    }

    @Test
    fun saveIsRefusedForAReducedImageAndOffersANewFile() {
        val targets = mutableListOf<Uri>()
        val model = modelWith(imageFrom(writable = true, width = 800)) { _, uri -> targets.add(uri) }
        model.requestSave()
        assertEquals(SaveStep.REDUCED_SIZE, model.ui.value.saveStep)
        model.confirmSaveStep()
        assertEquals(SaveStep.CHOOSE_FILE, model.ui.value.saveStep)
        assertTrue(targets.isEmpty())
    }

    @Test
    fun aDeniedOverwriteGoesToANewFile() {
        val model = modelWith(imageFrom(writable = true)) { _, _ -> throw SecurityException("read-only") }
        model.requestSave()
        waitFor("save") { !model.ui.value.saving }
        assertEquals(SaveStep.CHOOSE_FILE, model.ui.value.saveStep)
    }

    @Test
    fun onlyGalleryItemsCanBeAskedFor() {
        assertTrue(canRequestWrite(Uri.parse("content://media/external/images/media/12")))
        assertFalse(canRequestWrite(Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/12")))
        assertFalse(canRequestWrite(Uri.parse("content://com.android.providers.media.documents/document/image%3A12")))
    }

    @Test
    fun editsMadeDuringASaveStayUnsavedAndOutOfTheFile() {
        val release = CompletableDeferred<Unit>()
        var written: IntArray? = null
        val image = testImage()
        val model = modelWith(image) { rendering, _ ->
            release.await()
            written = IntArray(400 * 300).also { rendering.bitmap.getPixels(it, 0, 400, 0, 0, 400, 300) }
        }
        model.heal()
        val healed = image.pixels()
        model.save(Uri.parse("content://test/copy"))
        waitFor("snapshot") { !model.ui.value.busy }
        assertTrue(model.ui.value.saving)
        model.undo()
        waitFor("undo") { !model.ui.value.busy }
        release.complete(Unit)
        waitFor("save") { !model.ui.value.saving }
        assertArrayEquals(healed, written)
        assertTrue("the undo is not in the file", model.ui.value.dirty)
        model.redo()
        waitFor("redo") { !model.ui.value.busy }
        assertFalse(model.ui.value.dirty)
    }

    @Test
    fun aSharedImageCanBeReadThroughItsUri() {
        val image = imageFrom()
        val uri = runBlocking { shareImage(app, image.render(95)) }
        assertEquals("content", uri.scheme)
        assertEquals("image/png", app.contentResolver.getType(uri))
        val shared = runBlocking { loadImage(app.contentResolver, uri) }
        assertArrayEquals(image.pixels(), shared.pixels())
    }
}
