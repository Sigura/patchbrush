package com.patchbrush.tv

import android.Manifest
import android.app.Application
import android.hardware.input.InputManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.patchbrush.editor.CountingInpainter
import com.patchbrush.editor.EditorImage
import com.patchbrush.editor.EditorScreen
import com.patchbrush.editor.ImageSource
import com.patchbrush.editor.RectangleShape
import com.patchbrush.editor.ShadowRemote
import com.patchbrush.editor.Tool
import com.patchbrush.editor.bitmap
import com.patchbrush.editor.draw
import com.patchbrush.editor.file
import com.patchbrush.editor.isGalleryItem
import com.patchbrush.editor.saveScreenshot
import com.patchbrush.editor.testImage
import com.patchbrush.editor.testModel
import core.LRect
import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Resetter
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.InputDeviceBuilder
import java.io.File
import kotlin.math.pow

/** Two folders: Camera with images 1 to 5, the newest first, and Trips with 6 to 8. */
private class FakeLibrary : TvLibrary {
    var camera = (1..5).map(::image)
    var trips = (6..8).map(::image)
    val deleted = mutableListOf<Uri>()

    override suspend fun home() = TvHome(camera + trips, listOf(TvFolder(1, "Camera", camera[0], camera.size), TvFolder(2, "Trips", trips[0], trips.size)))
    override suspend fun images(folder: Long) = if (folder == 1L) camera else trips
    override suspend fun folderOf(uri: Uri) = listOf(camera, trips).find { all -> all.any { it.uri == uri } } ?: listOf(TvImage(uri, "", id = -1))
    override suspend fun thumbnail(image: TvImage): ImageBitmap = testImage(160, 90).bitmap.asImageBitmap()
    override fun canDelete(uri: Uri) = isGalleryItem(uri)

    override suspend fun delete(uri: Uri): Boolean {
        deleted += uri
        camera = camera.filter { it.uri != uri }
        trips = trips.filter { it.uri != uri }
        return true
    }

    companion object {
        fun uri(n: Int): Uri = Uri.parse("content://media/external/images/media/$n")
        fun image(n: Int) = TvImage(uri(n), "photo$n.png", id = n.toLong())
    }
}

/** At most one input device, which tests connect and disconnect. */
@Implements(InputManager::class)
class ShadowInputDevices {
    @Implementation
    fun getInputDeviceIds() = listOfNotNull(device?.id).toIntArray()

    @Implementation
    fun getInputDevice(id: Int) = device?.takeIf { it.id == id }

    @Implementation
    fun registerInputDeviceListener(listener: InputManager.InputDeviceListener, handler: Handler?) {
        listeners += listener
    }

    @Implementation
    fun unregisterInputDeviceListener(listener: InputManager.InputDeviceListener) {
        listeners -= listener
    }

    companion object {
        private var device: InputDevice? = null
        private val listeners = mutableSetOf<InputManager.InputDeviceListener>()

        fun connect(new: InputDevice?) {
            device = new
            listeners.toList().forEach { it.onInputDeviceChanged(0) }
        }

        @Resetter
        @JvmStatic
        fun reset() {
            device = null
            listeners.clear()
        }
    }
}

/** Uses only key events of a remote, and Back. The window is as large as a TV shows it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-television-mdpi-notouch", shadows = [ShadowRemote::class])
class TvModeTest {
    init {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val library = FakeLibrary()
    private val reviews = ReviewStore(PreferenceDataStoreFactory.create { File.createTempFile("reviews", ".preferences_pb").apply { delete() } })
    private val written = mutableListOf<Uri>()
    private val broken = mutableSetOf<Uri>()
    private var loadGate = CompletableDeferred(Unit)
    private var writeGate = CompletableDeferred(Unit)
    private var fillGate = CompletableDeferred(Unit)
    private val inpainter = CountingInpainter(object : Inpainter {
        override suspend fun fill(rgba: ByteArray, w: Int, h: Int, hole: ByteArray, opts: InpaintOptions, progress: (Float) -> Unit): ByteArray {
            fillGate.await()
            return ByteArray(rgba.size) { -1 }
        }
    })
    private val model = testModel(
        inpainter,
        load = { uri ->
            loadGate.await()
            if (uri in broken) throw java.io.IOException("broken")
            val bitmap = testImage().bitmap
            EditorImage(bitmap, bitmap.width, bitmap.height, ImageSource(uri, "photo.png", "image/png", writable = true))
        },
        write = { _, uri ->
            writeGate.await()
            written += uri
        },
    )
    private val canvas get() = model.canvas
    private val ui get() = model.ui.value
    private val size get() = canvas.image!!.document.run { width to height }

    private fun show(allowed: Boolean = true, removesAreas: Boolean = false) {
        if (allowed) shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        rule.setContent { EditorScreen(model, onSaved = {}, onNewWindow = {}, onExit = {}, library = library, reviews = reviews, removesAreas = removesAreas) }
        rule.waitForIdle()
    }

    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun press(code: Int, repeats: Int = 0) {
        for (i in 0..repeats + 1) {
            val now = SystemClock.uptimeMillis()
            val isUp = i > repeats
            val event = KeyEvent(now, now, if (isUp) KeyEvent.ACTION_UP else KeyEvent.ACTION_DOWN, code, if (isUp) 0 else i)
            shadowOf(event as InputEvent).setDevice(Shadow.newInstanceOf(InputDevice::class.java))
            // A dialog has a window of its own, which gets the keys.
            rule.runOnUiThread { WindowInspector.getGlobalWindowViews().last().dispatchKeyEvent(event) }
        }
        rule.waitForIdle()
    }

    private fun left() = press(KeyEvent.KEYCODE_DPAD_LEFT)
    private fun right() = press(KeyEvent.KEYCODE_DPAD_RIGHT)
    private fun up() = press(KeyEvent.KEYCODE_DPAD_UP)
    private fun down() = press(KeyEvent.KEYCODE_DPAD_DOWN)
    private fun ok() = press(KeyEvent.KEYCODE_DPAD_CENTER)

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    /** The window behind a dialog keeps its own focus, and comes first. */
    private val focused: String
        get() = rule.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty()

    /** Presses `arrow` until `text` has the focus. */
    private fun goTo(text: String, arrow: Int) {
        repeat(12) {
            if (focused == text) return
            press(arrow)
        }
        assertEquals(text, focused)
    }

    private fun waitForImage(n: Int) {
        waitUntil { canvas.image?.file?.uri == FakeLibrary.uri(n) && !ui.busy }
        rule.waitForIdle()
    }

    private fun open(removesAreas: Boolean = false) {
        show(removesAreas = removesAreas)
        ok()
        waitForImage(1)
    }

    private fun action(name: String) {
        if (rule.onAllNodes(hasText(name)).fetchSemanticsNodes().isEmpty()) ok()
        // To the left end of the row first.
        repeat(7) { left() }
        goTo(name, KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        waitUntil { !ui.busy && !ui.saving }
        rule.waitForIdle()
    }

    private fun screenshot(name: String) = rule.activity.draw(rule.onRoot()).saveScreenshot(name)

    @Test
    fun theArrowsReachEveryTileOfTheStartScreen() {
        show()
        assertEquals("photo1.png", focused)
        screenshot("tv-start")
        val seen = mutableSetOf(focused)
        repeat(6) { row ->
            repeat(4) {
                press(if (row % 2 == 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
                seen += focused
            }
            down()
            seen += focused
        }
        assertEquals((1..8).map { "photo$it.png" }.toSet() + setOf("Camera (5)", "Trips (3)"), seen)
    }

    @Test
    fun theRemoteReachesTheLicenceFromTheStartScreen() {
        show()
        goTo("About Patchbrush", KeyEvent.KEYCODE_DPAD_UP)
        ok()
        rule.onNodeWithText("https://github.com/Sigura/patchbrush", substring = true).assertExists()
        press(KeyEvent.KEYCODE_BACK)
        rule.onNodeWithText("https://github.com/Sigura/patchbrush", substring = true).assertDoesNotExist()
        assertEquals("About Patchbrush", focused)
    }

    @Test
    fun aFolderOpensAndBackReturnsToItsTile() {
        show()
        goTo("Camera (5)", KeyEvent.KEYCODE_DPAD_DOWN)
        right()
        assertEquals("Trips (3)", focused)
        ok()
        assertEquals("photo6.png", focused)
        right()
        ok()
        waitForImage(7)
        back()
        assertNull(model.opened.value)
        assertEquals("the image that was shown", "photo7.png", focused)
        back()
        assertEquals("Trips (3)", focused)
        assertFalse("the next Back leaves the app", rule.activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    @Test
    fun leftAndRightStepThroughTheFolder() {
        open()
        left()
        assertEquals("nothing before the first", FakeLibrary.uri(1), model.opened.value)
        for (n in 2..5) {
            right()
            waitForImage(n)
        }
        rule.onNodeWithText("5 / 5").assertExists()
        right()
        waitForImage(1)
    }

    @Test
    fun anImageThatCannotBeOpenedIsSkippedByHand() {
        broken += FakeLibrary.uri(2)
        open()
        right()
        waitUntil { ui.message != null }
        rule.waitForIdle()
        rule.onNodeWithText("This image could not be opened").assertExists()
        ok()
        rule.onNodeWithTag("tv-actions").assertDoesNotExist()
        right()
        waitForImage(3)
    }

    @Test
    fun theMessageAboutABrokenImageEndsWhenTheNextOneLoads() {
        broken += FakeLibrary.uri(2)
        open()
        right()
        waitUntil { ui.message != null }
        loadGate = CompletableDeferred()
        right()
        rule.onNodeWithText("This image could not be opened").assertDoesNotExist()
        rule.onNodeWithText("Opening…").assertExists()
        loadGate.complete(Unit)
        waitForImage(3)
    }

    @Test
    fun okOpensTheActionsAndBackClosesThemThenTheViewer() {
        open()
        screenshot("tv-viewer")
        ok()
        assertEquals("Rotate left", focused)
        assertEquals("the release of OK pressed no button", 400 to 300, size)
        screenshot("tv-actions")
        back()
        rule.onNodeWithTag("tv-actions").assertDoesNotExist()
        rule.onNodeWithTag("tv-viewer").assertIsFocused()
        back()
        assertNull(model.opened.value)
        assertEquals("photo1.png", focused)
    }

    @Test
    fun theActionsTurnCompareAndSave() {
        open()
        action("Rotate left")
        assertEquals(300 to 400, size)
        assertEquals("the button keeps the focus", "Rotate left", focused)
        action("Rotate right")
        assertEquals(400 to 300, size)
        action("Flip")
        assertTrue(ui.dirty)
        action("Compare")
        assertTrue(canvas.comparing)
        ok()
        assertFalse(canvas.comparing)
        action("Save")
        assertEquals(listOf(FakeLibrary.uri(1)), written)
        assertFalse(ui.dirty)
    }

    @Test
    fun cropShowsTheMiddleAndUpAndDownMoveTheFrame() {
        open()
        action("Crop")
        assertEquals("1:1", focused)
        assertEquals(50.0, canvas.crop!!.x, 1e-6)
        screenshot("tv-crop")
        down()
        assertEquals(58.0, canvas.crop!!.x, 1e-6)
        up()
        up()
        assertEquals(42.0, canvas.crop!!.x, 1e-6)
        goTo("16:9", KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("the other ratio starts in the middle", 37.5, canvas.crop!!.y, 1e-6)
        ok()
        waitUntil { !ui.busy && ui.dirty }
        rule.waitForIdle()
        assertEquals(400 to 225, size)
        assertEquals("Crop", focused)
        assertEquals(Tool.PAN, ui.tool)
    }

    @Test
    fun backCancelsTheCrop() {
        open()
        action("Crop")
        back()
        assertNull(canvas.crop)
        assertEquals("Crop", focused)
        assertFalse(ui.dirty)
    }

    @Test
    fun deletingAsksFirstAndShowsTheNextImage() {
        open()
        action("Delete")
        assertEquals("Cancel", focused)
        ok()
        assertEquals(emptyList<Uri>(), library.deleted)
        action("Delete")
        goTo("Delete", KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        waitForImage(2)
        assertEquals(listOf(FakeLibrary.uri(1)), library.deleted)
        rule.onNodeWithText("1 / 4").assertExists()
        rule.onNodeWithTag("tv-viewer").assertIsFocused()
    }

    @Test
    fun unsavedChangesAreAskedAboutBeforeTheNextImageAndBeforeLeaving() {
        open()
        action("Flip")
        back()
        right()
        rule.onNodeWithText("Save your changes?").assertExists()
        assertEquals(FakeLibrary.uri(1), model.opened.value)
        goTo("Save", KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        waitForImage(2)
        assertEquals(listOf(FakeLibrary.uri(1)), written)
        action("Flip")
        back()
        back()
        goTo("Discard", KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        assertNull(model.opened.value)
        assertEquals(1, written.size)
    }

    @Test
    fun leavingDuringASaveDoesNotOpenTheNextImageLater() {
        open()
        action("Flip")
        back()
        writeGate = CompletableDeferred()
        right()
        goTo("Save", KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        waitUntil { ui.saving && !ui.busy }
        back()
        goTo("Discard", KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        assertNull(model.opened.value)
        writeGate.complete(Unit)
        waitUntil { !ui.saving }
        assertEquals(listOf(FakeLibrary.uri(1)), written)
        assertNull(model.opened.value)
    }

    private val area get() = (canvas.dragged as RectangleShape).rect

    @Test
    fun talkBackCanBrowseAndPlaceAndRemoveAnArea() {
        open(removesAreas = true)
        fun actions(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Previous image", "Next image", "Actions"), actions("tv-viewer").map { it.label })
        action("Remove area")
        assertEquals(LRect(170.0, 120.0, 60.0, 60.0), area)
        val moves = actions("tv-area")
        assertEquals(listOf("Move left", "Move right", "Move up", "Move down"), moves.map { it.label })
        rule.runOnIdle { moves[1].action() }
        assertEquals("the same step as the right arrow", LRect(185.0, 120.0, 60.0, 60.0), area)
        rule.onNodeWithTag("tv-area").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil { ui.dirty && !ui.busy }
        assertEquals(1, inpainter.calls)
    }

    @Test
    fun theArrowsPlaceAnAreaAndOkRemovesIt() {
        open(removesAreas = true)
        action("Remove area")
        assertEquals(LRect(170.0, 120.0, 60.0, 60.0), area)
        screenshot("tv-area")
        assertReadable()
        right()
        up()
        assertEquals("a quarter of its size", LRect(185.0, 105.0, 60.0, 60.0), area)
        press(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 10)
        assertEquals("a long press does not move it", 215.0, area.x + area.w / 2, 1e-6)
        assertEquals(60 * 1.05.pow(10), area.w, 1e-6)
        assertEquals(60.0, area.h, 1e-6)
        press(KeyEvent.KEYCODE_DPAD_UP, repeats = 3)
        assertTrue(area.h < 60)
        ok()
        waitUntil { ui.dirty && !ui.busy }
        rule.waitForIdle()
        assertEquals(1, inpainter.calls)
        assertEquals("Remove area", focused)
        assertNull(canvas.dragged)
        assertNull(canvas.selection)
        model.undo()
        waitUntil { !ui.busy }
        assertFalse("one step", ui.dirty)
    }

    @Test
    fun backCancelsTheAreaAndARunningFill() {
        open(removesAreas = true)
        action("Remove area")
        back()
        assertNull(canvas.dragged)
        assertEquals("Remove area", focused)
        assertEquals(0, inpainter.calls)
        fillGate = CompletableDeferred()
        ok()
        ok()
        waitUntil { inpainter.calls == 1 }
        back()
        waitUntil { !ui.busy }
        rule.waitForIdle()
        assertEquals("Remove area", focused)
        assertFalse(ui.dirty)
        assertNull(canvas.dragged)
        assertNull(canvas.selection)
    }

    @Test
    fun onlyTheDebugActivityRemovesAreas() {
        open()
        ok()
        rule.onNodeWithText("Remove area").assertDoesNotExist()
    }

    /** Opens the folder with 5 images and starts its review. */
    private fun startReview() {
        show()
        goTo("Camera (5)", KeyEvent.KEYCODE_DPAD_DOWN)
        ok()
        goTo("Review this folder", KeyEvent.KEYCODE_DPAD_UP)
        ok()
        waitForImage(1)
    }

    private fun waitForSummary() {
        waitUntil { rule.onAllNodes(hasTestTag("review-summary")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    @Test
    fun theArrowsReviewAFolderAndNothingIsDeletedBeforeTheEnd() {
        startReview()
        rule.onNodeWithText("1 / 5, to delete: 0").assertExists()
        screenshot("review")
        right()
        waitForImage(2)
        up()
        waitForImage(3)
        down()
        waitForImage(4)
        left()
        waitForImage(3)
        rule.onNodeWithText("Skipped").assertExists()
        up()
        waitForImage(4)
        press(KeyEvent.KEYCODE_DPAD_UP, repeats = 5)
        waitForImage(5)
        rule.onNodeWithText("5 / 5, to delete: 3").assertExists()
        assertReadable()
        down()
        waitForSummary()
        assertReadable(scrolls = true)
        screenshot("review-summary")
        assertEquals(emptyList<Uri>(), library.deleted)
        rule.onNodeWithText("Kept: 1. To delete: 3. Skipped: 1").assertExists()
        assertEquals("Not now", focused)

        goTo("photo2.png", KeyEvent.KEYCODE_DPAD_DOWN)
        ok()
        rule.onNodeWithText("Kept: 2. To delete: 2. Skipped: 1").assertExists()
        assertEquals("Not now", focused)
        goTo("Delete marked (2)", KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        waitUntil { library.deleted.size == 2 }
        rule.waitForIdle()
        assertEquals(listOf(3, 4).map(FakeLibrary::uri), library.deleted)
        assertEquals("Done", focused)
        ok()
        waitUntil { focused == "photo1.png" }
        rule.onNodeWithText("Review this folder").assertExists()
    }

    @Test
    fun aReviewContinuesWhereItWasLeft() {
        startReview()
        up()
        waitForImage(2)
        right()
        waitForImage(3)
        back()
        assertNull(model.opened.value)
        waitUntil { rule.onAllNodes(hasText("Continue the review")).fetchSemanticsNodes().isNotEmpty() }
        goTo("Continue the review", KeyEvent.KEYCODE_DPAD_UP)
        ok()
        waitForImage(3)
        rule.onNodeWithText("3 / 5, to delete: 1").assertExists()
    }

    @Test
    fun okOffersTheEditsInAReviewAndUnsavedOnesAreAskedAbout() {
        startReview()
        ok()
        rule.onNodeWithTag("tv-actions").assertExists()
        rule.onNodeWithText("Delete").assertDoesNotExist()
        action("Flip")
        back()
        right()
        rule.onNodeWithText("Save your changes?").assertExists()
        rule.onNodeWithText("1 / 5, to delete: 0").assertExists()
        goTo("Save", KeyEvent.KEYCODE_DPAD_RIGHT)
        ok()
        waitForImage(2)
        assertEquals(listOf(FakeLibrary.uri(1)), written)
        rule.onNodeWithText("2 / 5, to delete: 0").assertExists()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp-mdpi-finger")
    fun aFingerReviewsAFolderFromTheNormalEditor() {
        show()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Browse and review folders").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("tv-grid").performScrollToNode(hasText("Trips (3)"))
        rule.onNodeWithText("Trips (3)").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Review this folder").performClick()
        waitForImage(6)
        screenshot("review-phone")
        rule.onNodeWithText("OK: actions").performClick()
        rule.onNodeWithText("Save").assertIsDisplayed()
        back()
        rule.onNodeWithText("↑ Mark to delete").performClick()
        waitForImage(7)
        rule.onNodeWithText("→ Keep").performClick()
        waitForImage(8)
        rule.onNodeWithText("↓ Skip").performClick()
        waitForSummary()
        rule.onNodeWithText("Delete marked (1)").performClick()
        waitUntil { library.deleted.isNotEmpty() }
        assertEquals(listOf(FakeLibrary.uri(6)), library.deleted)
        rule.waitForIdle()
        rule.onNodeWithText("Done").performClick()
        waitUntil { rule.onAllNodes(hasText("photo7.png")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("photo7.png").performClick()
        waitForImage(7)
        rule.onNodeWithTag("tv-grid").assertDoesNotExist()
        rule.onNodeWithContentDescription("More options").assertExists()
    }

    /** Checks that all text has at least 12 sp and stays out of the outer 5%, where only a grid may scroll it to. */
    private fun assertReadable(scrolls: Boolean = false) {
        val nodes = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty())
        for (node in nodes) {
            val text = node.config[SemanticsProperties.Text].joinToString()
            val layouts = mutableListOf<TextLayoutResult>()
            rule.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
            assertTrue(text, layouts.all { it.layoutInput.style.fontSize.value >= 12f })
            val box = node.boundsInRoot
            assertTrue("$text $box", scrolls || box.left >= 48 && box.top >= 27 && box.right <= 912 && box.bottom <= 513)
        }
    }

    @Test
    fun textIsLargeEnoughAndInTheSafeArea() {
        show()
        assertReadable(scrolls = true)
        goTo("Camera (5)", KeyEvent.KEYCODE_DPAD_DOWN)
        val tile = rule.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        assertTrue("$tile", tile.left >= 48 && tile.bottom <= 513)
        ok()
        ok()
        waitForImage(1)
        assertReadable()
        ok()
        assertReadable()
        action("Crop")
        assertReadable()
    }

    @Test
    @Config(shadows = [ShadowInputDevices::class])
    fun aMouseSwitchesToTheNormalEditorAndBackWithTheSameImage() {
        open()
        ShadowInputDevices.connect(InputDeviceBuilder.newBuilder().setId(7).setSources(InputDevice.SOURCE_MOUSE).build())
        rule.waitForIdle()
        rule.onNodeWithTag("tool-BRUSH").assertExists()
        assertEquals(FakeLibrary.uri(1), canvas.image!!.file!!.uri)
        ShadowInputDevices.connect(null)
        rule.waitForIdle()
        rule.onNodeWithTag("tool-BRUSH").assertDoesNotExist()
        rule.onNodeWithTag("tv-viewer").assertIsFocused()
    }

    @Test
    fun withoutAccessTheOnlyButtonAsksForIt() {
        show(allowed = false)
        assertEquals("Allow access", focused)
        ok()
        assertEquals(
            listOf(Manifest.permission.READ_MEDIA_IMAGES),
            shadowOf(rule.activity).lastRequestedPermission.requestedPermissions.toList(),
        )
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-television-mdpi-finger")
    fun aTvWithATouchscreenGetsTheNormalEditor() {
        show()
        rule.onNodeWithTag("canvas").assertExists()
        rule.onNodeWithTag("tv-grid").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-mdpi-notouch")
    fun aLaptopWithoutATouchscreenGetsTheNormalEditor() {
        show()
        rule.onNodeWithTag("tool-BRUSH").assertExists()
    }
}
