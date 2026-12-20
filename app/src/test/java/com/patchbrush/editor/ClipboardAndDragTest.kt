package com.patchbrush.editor

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.view.DragEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.patchbrush.R
import core.LRect
import core.Point
import core.document.SizeLimit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.IOException

/** Copies go through real PNG files and the clipboard. [testImage] is 400 x 300. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-mdpi")
class ClipboardAndDragTest {
    init {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        forgetCacheFolder()
    }

    /** FileProvider keeps it in a static field, but it is another one in every test, also in those of other classes. */
    @After
    fun forgetCacheFolder() = ReflectionHelpers.getStaticField<MutableMap<*, *>>(FileProvider::class.java, "sCache").clear()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val clipboard = app.getSystemService(ClipboardManager::class.java)
    private val store = testStore().also { runBlocking { it.save(ToolSettings(tolerance = 50)) } }
    private var exports = 0
    private var loadGate = CompletableDeferred(Unit)
    private val model = testModel(
        store = store,
        load = {
            loadGate.await()
            when (it) {
                DROPPED -> EditorImage(red(), 100, 50, ImageSource(it, "Dropped", "image/png", false))
                MISSING -> throw IOException()
                else -> loadImage(app.contentResolver, it)
            }
        },
        share = { exports++; shareImage(app, it) },
        toClipboard = { exports++; clipboard.setPrimaryClip(ClipData.newUri(app.contentResolver, null, shareImage(app, it, CLIPBOARD_FOLDER))) },
    )
    private val canvas get() = model.canvas
    private val ui get() = model.ui.value
    private val image = testImage()
    private val document get() = image.document

    private fun red() = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(RED) }

    private fun show(image: EditorImage? = this.image) {
        waitUntil { ui.settings.tolerance == 50 }
        if (image != null) canvas.show(image)
        rule.setContent { EditorScreen(model, onSaved = {}, onNewWindow = {}, onExit = {}) }
        rule.waitForIdle()
    }

    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun settle() {
        waitUntil { !ui.busy }
        rule.waitForIdle()
    }

    private fun ctrl(key: Key) {
        rule.onNodeWithTag("canvas").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(key) } }
        settle()
    }

    /** The triangle below the diagonal of the square from (100, 100) to (200, 200). */
    private fun selectTriangle() {
        val mask = ByteArray(400 * 300) { if (inTriangle(it % 400, it / 400)) 1 else 0 }
        canvas.selection = image.selection(mask)
    }

    private fun inTriangle(x: Int, y: Int) = x in 100..199 && y in 100..199 && x - 100 <= y - 100

    private fun pixelsOf(index: Int): IntArray {
        val bitmap = document.layers[index].surface.toBitmap()
        return IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
    }

    @Test
    fun onlyDragsThatCanCarryAnImageAreAccepted() {
        for (types in listOf(
            listOf("image/png"), listOf("image/*"), listOf("text/plain", "image/jpeg"), listOf("image/heic", ClipDescription.MIMETYPE_TEXT_URILIST),
            listOf(ClipDescription.MIMETYPE_TEXT_URILIST), listOf("application/octet-stream"), listOf("*/*"),
        )) assertTrue("$types", mayBeImage(types))
        for (types in listOf(
            emptyList(), listOf("text/plain"), listOf("text/html", "text/plain"), listOf("application/pdf", ClipDescription.MIMETYPE_TEXT_URILIST),
            listOf("video/mp4"), listOf("text/plain", ClipDescription.MIMETYPE_TEXT_URILIST), listOf("application/vnd.android.intent"),
        )) assertFalse("$types", mayBeImage(types))
    }

    @Test
    fun aCopiedSelectionIsPastedAsALayerThatIsTransparentOutsideIt() {
        show()
        val before = pixelsOf(0)
        selectTriangle()
        ctrl(Key.C)
        assertFalse("a copy changes nothing", ui.canUndo)
        assertEquals("image/png", clipboard.primaryClip!!.description.getMimeType(0))
        ctrl(Key.V)
        assertEquals(2, document.layers.size)
        assertEquals(LRect(150.0, 100.0, 100.0, 100.0), document.active.place)
        val pasted = pixelsOf(1)
        for (i in pasted.indices) {
            val x = i % 100 + 100
            val y = i / 100 + 100
            assertEquals("$x, $y", if (inTriangle(x, y)) before[y * 400 + x] else 0, pasted[i])
        }
        assertArrayEquals(before, pixelsOf(0))
    }

    @Test
    fun whatIsOnTheClipboardOutlivesTheCleanupOfSharedFiles() {
        show()
        ctrl(Key.C)
        val shared = runBlocking { shareImage(app, image.render(95)) }
        val old = System.currentTimeMillis() - 2 * 24 * 60 * 60 * 1000L
        for (folder in listOf(SHARED_FOLDER, CLIPBOARD_FOLDER)) {
            for (copy in File(app.cacheDir, folder).listFiles()!!) assertTrue(copy.setLastModified(old))
        }
        runBlocking { shareImage(app, image.render(95)) }
        assertThrows(IOException::class.java) { app.contentResolver.openInputStream(shared) }
        ctrl(Key.V)
        assertEquals(2, document.layers.size)
    }

    @Test
    fun cuttingASelectionIsOneStep() {
        show()
        val before = pixelsOf(0)
        selectTriangle()
        ctrl(Key.X)
        val after = pixelsOf(0)
        for (i in after.indices) assertEquals("pixel $i", if (inTriangle(i % 400, i / 400)) 0 else before[i], after[i])
        assertTrue(clipboard.hasPrimaryClip())
        model.undo()
        settle()
        assertFalse(ui.canUndo)
        assertArrayEquals(before, pixelsOf(0))
    }

    @Test
    fun withoutASelectionCutTakesTheLayerAndLeavesTheLastOneEmpty() {
        show()
        val background = pixelsOf(0)
        model.pasteLayer(DROPPED)
        settle()
        ctrl(Key.X)
        assertEquals(1, document.layers.size)
        ctrl(Key.V)
        assertEquals(LRect(150.0, 125.0, 100.0, 50.0), document.active.place)
        assertTrue(pixelsOf(1).all { it == RED })
        model.undo()
        settle()

        ctrl(Key.X)
        assertEquals(1, document.layers.size)
        assertTrue(pixelsOf(0).all { it == 0 })
        model.undo()
        settle()
        assertArrayEquals(background, pixelsOf(0))
    }

    @Test
    fun whatOneBitmapCannotHoldIsNotCopied() {
        val limits = ImageLimits(SizeLimit(100, 10_000), pixels = 1_000_000)
        val large = EditorImage(testImage().bitmap, 400, 300, limits = limits)
        show(large)
        for (copy in listOf(model::copy, model::cut)) {
            copy()
            settle()
            assertEquals(R.string.copy_too_large, ui.message?.text)
        }
        assertEquals(0, exports)
        assertFalse(ui.canUndo)
        assertFalse(clipboard.hasPrimaryClip())

        canvas.selection = large.selection(ByteArray(400 * 300) { if (it % 400 < 100 && it / 400 < 100) 1 else 0 })
        model.copy()
        settle()
        assertEquals(1, exports)
    }

    @Test
    fun aSelectionBesideTheLayerCopiesNothing() {
        show()
        model.pasteLayer(DROPPED)
        settle()
        canvas.selection = image.selection(ByteArray(400 * 300) { if (it == 0) 1 else 0 })
        model.copy()
        settle()
        assertEquals(R.string.copy_empty, ui.message?.text)
        assertEquals(0, exports)
    }

    private fun composeView(): View {
        fun find(view: View): View? =
            if (view.javaClass.simpleName == "AndroidComposeView") view else (view as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        return find(rule.activity.window.decorView)!!
    }

    private fun send(action: Int, clip: ClipData, at: Offset = Offset.Zero) = rule.runOnUiThread {
        val event = ReflectionHelpers.callConstructor(DragEvent::class.java)
        ReflectionHelpers.setField(event, "mAction", action)
        ReflectionHelpers.setField(event, "mX", at.x)
        ReflectionHelpers.setField(event, "mY", at.y)
        ReflectionHelpers.setField(event, "mClipDescription", clip.description)
        if (action == DragEvent.ACTION_DROP) ReflectionHelpers.setField(event, "mClipData", clip)
        composeView().dispatchDragEvent(event)
    }.also { rule.waitForIdle() }

    private fun onScreen(x: Double, y: Double): Offset {
        val p = canvas.view.toScreen(Point(x, y))
        return rule.onNodeWithTag("canvas").fetchSemanticsNode().positionInRoot + Offset(p.x.toFloat(), p.y.toFloat())
    }

    private val dropped = ClipData("", arrayOf("image/png"), ClipData.Item(DROPPED))

    @Test
    fun aDroppedImageBecomesALayerWhereItWasDropped() {
        show()
        val node = rule.onNodeWithTag("canvas")
        val without = rule.activity.draw(node).getPixel(1, 1)
        val at = onScreen(80.0, 60.0)
        assertTrue(send(DragEvent.ACTION_DRAG_STARTED, dropped))
        send(DragEvent.ACTION_DRAG_ENTERED, dropped)
        send(DragEvent.ACTION_DRAG_LOCATION, dropped, at)
        assertNotEquals("an outline", without, rule.activity.draw(node).getPixel(1, 1))
        assertTrue(send(DragEvent.ACTION_DROP, dropped, at))
        send(DragEvent.ACTION_DRAG_ENDED, dropped)
        settle()
        assertEquals(without, rule.activity.draw(node).getPixel(1, 1))
        assertEquals(2, document.layers.size)
        val place = document.active.place
        assertEquals(30.0, place.x, 1.0)
        assertEquals(35.0, place.y, 1.0)
        model.undo()
        settle()
        assertFalse(ui.canUndo)
    }

    @Test
    fun anImageDroppedOnTheStartScreenOpens() {
        show(image = null)
        val at = rule.onNodeWithTag("canvas").fetchSemanticsNode().boundsInRoot.center
        send(DragEvent.ACTION_DRAG_STARTED, dropped)
        send(DragEvent.ACTION_DRAG_LOCATION, dropped, at)
        assertTrue(send(DragEvent.ACTION_DROP, dropped, at))
        waitUntil { canvas.image != null }
        assertEquals(100, canvas.image!!.width)
        assertFalse(ui.canUndo)
    }

    @Test
    fun aDropWithoutAFileIsRefused() {
        show()
        val link = ClipData("", arrayOf("image/png"), ClipData.Item(Uri.parse("https://example.com/a.png")))
        val at = onScreen(80.0, 60.0)
        send(DragEvent.ACTION_DRAG_STARTED, link)
        send(DragEvent.ACTION_DRAG_LOCATION, link, at)
        assertFalse(send(DragEvent.ACTION_DROP, link, at))
        assertEquals(1, document.layers.size)
    }

    @Test
    fun theAccessToADroppedFileIsGivenUpOnceAlsoWhenItCannotBeRead() {
        show()
        var released = 0
        loadGate = CompletableDeferred()
        model.pasteLayer(DROPPED, Point(0.0, 0.0)) { released++ }
        assertEquals("not before it is decoded", 0, released)
        model.pasteLayer(DROPPED, Point(0.0, 0.0)) { released += 10 }
        assertEquals("refused while busy", 10, released)
        loadGate.complete(Unit)
        settle()
        waitUntil { released == 11 }
        model.pasteLayer(MISSING, Point(0.0, 0.0)) { released += 100 }
        waitUntil { released == 111 }
        assertEquals(R.string.drop_failed, ui.message?.text)
    }

    @Test
    fun aLongPressOnALayerRowExportsItAndATapSelectsIt() {
        show()
        model.pasteLayer(DROPPED)
        settle()
        val row = rule.onNodeWithTag("layer-0").performScrollTo()
        row.performTouchInput { down(center); advanceEventTime(1_000); move() }
        waitUntil { exports == 1 }
        row.performTouchInput { up() }
        settle()
        row.assertIsNotSelected()
        row.performClick()
        settle()
        row.assertIsSelected()
        assertEquals(1, exports)
    }

    @Test
    fun anExportedLayerIsAReadablePng() {
        show()
        model.pasteLayer(DROPPED)
        settle()
        model.setLayerVisible(1, false)
        settle()
        var uri: Uri? = null
        rule.runOnUiThread { MainScope().launch { uri = model.exportLayer(1) } }
        waitUntil { uri != null }
        assertEquals("image/png", app.contentResolver.getType(uri!!))
        val exported = runBlocking { loadImage(app.contentResolver, uri!!) }
        assertEquals("Dropped.png", exported.source!!.name)
        assertTrue(exported.pixels().all { it == RED })
        assertNull("says nothing when it works", ui.message)
    }

    private companion object {
        const val RED = 0xFFFF0000.toInt()
        val DROPPED: Uri = Uri.parse("content://test/dropped")
        val MISSING: Uri = Uri.parse("content://test/missing")
    }
}
