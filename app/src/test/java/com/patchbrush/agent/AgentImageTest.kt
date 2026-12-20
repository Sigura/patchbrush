package com.patchbrush.agent

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.editor.ImageLimits
import com.patchbrush.editor.bitmap
import com.patchbrush.editor.testImage
import core.document.SizeLimit
import core.session.EditError
import core.session.EditOperation.CropToRatio
import core.session.EditSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
class AgentImageTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val photo = "content://photos/1"
    private val copy = "content://photos/2"
    private val files = mutableMapOf<String, ByteArray>()
    private val grants = mutableSetOf<Pair<String, Int>>()
    private var limits = ImageLimits()
    private var ids = 0

    private val context = object : ContextWrapper(app) {
        override fun checkUriPermission(uri: Uri?, pid: Int, uid: Int, modeFlags: Int) =
            if (uri.toString() to modeFlags in grants) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    private val session = EditSession(
        openFile = { uri, _ -> AgentImage.open(context, uri, limits) },
        newId = { "${++ids}" },
        now = { 0 },
    )

    private fun put(uri: String, content: ByteArray) {
        files[uri] = content
        shadowOf(app.contentResolver).registerInputStreamSupplier(Uri.parse(uri)) { files.getValue(uri).inputStream() }
        shadowOf(app.contentResolver).registerOutputStreamSupplier(Uri.parse(uri)) {
            object : ByteArrayOutputStream() {
                override fun close() {
                    files[uri] = toByteArray()
                }
            }
        }
    }

    private fun encoded(format: Bitmap.CompressFormat) =
        ByteArrayOutputStream().also { testImage().bitmap.compress(format, 95, it) }.toByteArray()

    private fun allow(uri: String, vararg flags: Int) = flags.forEach { grants += uri to it }

    private fun pixels(bitmap: Bitmap) = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }

    private fun pixels(uri: String) = files.getValue(uri).let { pixels(BitmapFactory.decodeByteArray(it, 0, it.size)) }

    private inline fun <reified E : Throwable> fails(crossinline action: suspend () -> Unit) {
        assertThrows(E::class.java) { runBlocking { action() } }
    }

    @Test
    fun aCroppedPhotoIsWrittenOnlyWithWriteAccess() = runBlocking {
        val original = encoded(Bitmap.CompressFormat.PNG)
        put(photo, original)
        allow(photo, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val opened = session.open(photo)
        assertEquals(listOf(400, 300, "image/png"), listOf(opened.width, opened.height, opened.mimeType))
        assertFalse(opened.canOverwrite)
        session.apply(opened.id, CropToRatio(1, 1))
        fails<EditError.NoWriteAccess> { session.save(opened.id) }
        fails<EditError.NoWriteAccess> { session.save(opened.id, copy) }
        assertArrayEquals("the photo is untouched", original, files[photo])

        allow(photo, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertTrue(session.describe(opened.id).canOverwrite)
        val saved = session.save(opened.id)
        assertEquals(photo, saved.uri)
        assertEquals(files.getValue(photo).size.toLong(), saved.bytes)
        assertArrayEquals(pixels(Bitmap.createBitmap(testImage().bitmap, 50, 0, 300, 300)), pixels(photo))
        assertFalse(session.describe(opened.id).hasUnsavedChanges)
    }

    @Test
    fun aCopyLeavesTheOriginalAlone() = runBlocking {
        val original = encoded(Bitmap.CompressFormat.PNG)
        put(photo, original)
        put(copy, ByteArray(0))
        allow(photo, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        allow(copy, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val id = session.open(photo).id
        assertEquals(copy, session.save(id, copy).uri)
        assertArrayEquals(pixels(testImage().bitmap), pixels(copy))
        assertArrayEquals(original, files[photo])
    }

    @Test
    fun aFormatTheAppCannotWriteIsSavedAsACopyInAnother() = runBlocking {
        // One transparent pixel.
        val gif = "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"
        put(photo, Base64.getDecoder().decode(gif))
        put(copy, ByteArray(0))
        allow(photo, Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        allow(copy, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val opened = session.open(photo)
        assertEquals("image/gif", opened.mimeType)
        assertFalse(opened.canOverwrite)
        fails<EditError.NotReplaceable> { session.save(opened.id) }
        assertEquals("image/png", session.save(opened.id, copy).mimeType)
        assertArrayEquals("PNG".toByteArray(), files.getValue(copy).copyOfRange(1, 4))
    }

    @Test
    fun onlyGrantedContentUrisOpen() {
        put(photo, encoded(Bitmap.CompressFormat.PNG))
        fails<EditError.NoReadAccess> { session.open(photo) }
        val file = "file:///data/photo.png"
        allow(file, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        fails<EditError.NoReadAccess> { session.open(file) }
    }

    @Test
    fun whatIsNoImageDoesNotOpen() {
        put(photo, "text".toByteArray())
        allow(photo, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        fails<EditError.NotAnImage> { session.open(photo) }
    }

    @Test
    fun aTooLargePhotoIsRefusedInsteadOfReduced() {
        put(photo, encoded(Bitmap.CompressFormat.PNG))
        allow(photo, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        limits = ImageLimits(SizeLimit(side = 4096, pixels = 100_000))
        val error = assertThrows(EditError.TooLarge::class.java) { runBlocking { session.open(photo) } }
        assertEquals(listOf(120_000L, 100_000L), listOf(error.pixels, error.limit))
    }

    @Test
    fun aFailedWriteIsReported() = runBlocking {
        put(photo, encoded(Bitmap.CompressFormat.PNG))
        allow(photo, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        allow(copy, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        shadowOf(app.contentResolver).registerOutputStreamSupplier(Uri.parse(copy)) { throw IOException("No space left") }
        val id = session.open(photo).id
        fails<EditError.WriteFailed> { session.save(id, copy) }
    }
}
