package com.patchbrush

import android.app.ActivityManager
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.result.ActivityResult
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.editor.CropRatio
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.SizeMode
import com.patchbrush.editor.Tool
import com.patchbrush.editor.ToolSettings
import com.patchbrush.editor.ToolSettingsStore
import com.patchbrush.editor.bitmap
import com.patchbrush.editor.testImage
import com.patchbrush.editor.testModel
import com.patchbrush.editor.testStore
import com.patchbrush.editor.toBitmap
import core.LRect
import core.document.Turn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h900dp-mdpi")
class DesktopWindowsTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val photo = Uri.parse("content://test/photo.png")

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun window(): ActivityController<MainActivity> {
        val png = ByteArrayOutputStream().also { testImage().bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        shadowOf(app.contentResolver).registerInputStreamSupplier(photo) { png.toByteArray().inputStream() }
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_VIEW, photo)).setup()
        waitFor("the image") { controller.model.canvas.image != null }
        return controller
    }

    private val ActivityController<MainActivity>.model get() = ViewModelProvider(get())[EditorViewModel::class.java]

    private fun MainActivity.rightClick() {
        val now = SystemClock.uptimeMillis()
        val pointer = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val at = MotionEvent.PointerCoords().apply { x = 200f; y = 300f }
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val buttons = if (action == MotionEvent.ACTION_DOWN) MotionEvent.BUTTON_SECONDARY else 0
            val event = MotionEvent.obtain(now, now, action, 1, arrayOf(pointer), arrayOf(at), 0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
            dispatchTouchEvent(event)
            event.recycle()
        }
    }

    private fun MainActivity.mouseBackKey() {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            dispatchKeyEvent(KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, 0, 0, 0, 0, 0, InputDevice.SOURCE_MOUSE))
        }
    }

    @Test
    fun backIsDroppedFor500MsAfterTheLastRightClick() {
        var backs = 0
        val dispatcher = OnBackPressedDispatcher { backs++ }
        val guard = RightClickGuard(dispatcher)
        fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

        dispatcher.onBackPressed()
        assertEquals("without a right-click", 1, backs)

        guard.rightPressed()
        dispatcher.onBackPressed()
        pass(499)
        dispatcher.onBackPressed()
        assertEquals("within 500 ms", 1, backs)

        guard.rightPressed()
        pass(499)
        dispatcher.onBackPressed()
        assertEquals("a second right-click starts the time again", 1, backs)

        pass(1)
        dispatcher.onBackPressed()
        assertEquals("after 500 ms", 2, backs)
    }

    @Test
    fun aRightClickNeitherClosesTheEditorNorAsksToSave() {
        val controller = window()
        val activity = controller.get()
        fun rightClickThenBack(back: () -> Unit) {
            activity.rightClick()
            back()
            rule.waitForIdle()
            rule.onNodeWithText("Save your changes?").assertDoesNotExist()
            assertFalse(activity.isFinishing)
        }
        rightClickThenBack { activity.mouseBackKey() }
        rightClickThenBack { activity.onBackPressedDispatcher.onBackPressed() }

        controller.model.turn(Turn.RIGHT)
        waitFor("the turn") { controller.model.ui.value.run { dirty && !busy } }
        rule.waitForIdle()
        rightClickThenBack { activity.mouseBackKey() }
        rightClickThenBack { activity.onBackPressedDispatcher.onBackPressed() }

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(RIGHT_CLICK_BACK_MS))
        activity.onBackPressedDispatcher.onBackPressed()
        rule.onNodeWithText("Save your changes?").assertExists()
    }

    /** A palm rests on the screen and is the first pointer. */
    private fun MainActivity.penInPlace(action: Int, pressure: Float, time: Long) {
        val at = rule.onNodeWithTag("canvas").fetchSemanticsNode().boundsInWindow.center
        fun pointer(id: Int, type: Int) = MotionEvent.PointerProperties().apply { this.id = id; toolType = type }
        fun coords(dx: Float, pressure: Float) = MotionEvent.PointerCoords().apply { x = at.x + dx; y = at.y; this.pressure = pressure; size = 1f }
        val pointers = arrayOf(pointer(0, MotionEvent.TOOL_TYPE_FINGER), pointer(1, MotionEvent.TOOL_TYPE_STYLUS))
        val places = arrayOf(coords(100f, 0.5f), coords(0f, pressure))
        val source = InputDevice.SOURCE_TOUCHSCREEN or InputDevice.SOURCE_STYLUS
        val event = MotionEvent.obtain(0, time, action, if (action == MotionEvent.ACTION_DOWN) 1 else 2, pointers, places, 0, 0, 1f, 1f, 0, 0, source, 0)
        dispatchTouchEvent(event)
        event.recycle()
        rule.waitForIdle()
    }

    @Test
    fun pressingThePenHarderWithoutMovingItWidensTheHealMaskAndTheBrush() {
        val controller = window()
        val activity = controller.get()
        val model = controller.model
        val image = model.canvas.image!!
        fun press(tool: Tool, whileDown: () -> Unit) {
            model.selectTool(tool)
            rule.waitForIdle()
            val penIndex = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
            activity.penInPlace(MotionEvent.ACTION_DOWN, 0f, 5)
            activity.penInPlace(MotionEvent.ACTION_POINTER_DOWN or penIndex, 0.25f, 10)
            activity.penInPlace(MotionEvent.ACTION_MOVE, 1f, 20)
            whileDown()
            activity.penInPlace(MotionEvent.ACTION_POINTER_UP or penIndex, 0f, 30)
            activity.penInPlace(MotionEvent.ACTION_CANCEL, 0f, 40)
        }
        model.changeSettings(
            ToolSettings(sizeMode = SizeMode.IMAGE, sizeImage = 40f, hardness = 1f, color = 0xFFFF0000.toInt(), pressureSize = true, pressureMask = true, autoApply = false, pickOnSelect = false),
        )
        press(Tool.HEAL) { assertEquals(listOf(1.0), model.canvas.stroke!!.shares!!.toList()) }
        press(Tool.BRUSH) {}
        waitFor("the stroke") { model.ui.value.run { canUndo && !busy } }
        val bitmap = image.document.active.surface.toBitmap()
        val red = (0 until bitmap.height).count { bitmap.getPixel(bitmap.width / 2, it) == 0xFFFF0000.toInt() }
        assertEquals(40f, red.toFloat(), 2f)
    }

    @Test
    fun resizingTheWindowKeepsTheDocumentTheZoomAndTheTool() {
        val controller = window()
        val activity = controller.get()
        val model = controller.model
        rule.onNodeWithTag("tool-HEAL").performScrollTo().performClick()
        model.canvas.zoomBy(3f, 100f, 100f)
        val document = model.canvas.image?.document
        val scale = model.canvas.view.scale
        assertNotNull(document)

        for (width in (400..1800 step 100) + (1700 downTo 400 step 100)) {
            RuntimeEnvironment.setQualifiers("w${width}dp-h900dp")
            controller.configurationChange(RuntimeEnvironment.getApplication().resources.configuration)
            rule.waitForIdle()
            assertSame("$width dp: the activity", activity, controller.get())
            assertSame("$width dp: the document", document, model.canvas.image?.document)
            assertEquals("$width dp: the zoom", scale, model.canvas.view.scale, 0.0)
            assertEquals("$width dp: the tool", Tool.HEAL, model.ui.value.tool)
            rule.onNodeWithTag("tool-HEAL").assertIsSelected()
            assertEquals("$width dp: options pane", width >= 840, shown("options-pane"))
            assertEquals("$width dp: layers pane", width >= 1600, shown("layers-pane"))
            val canvas = rule.onNodeWithTag("canvas").fetchSemanticsNode().size.width
            val beside = when {
                width < 600 -> 0
                width < 840 -> 80
                width < 1600 -> 80 + 320
                else -> 80 + 320 + 280
            }
            assertEquals("$width dp: the canvas", width - beside, canvas)
        }
    }

    @Test
    @Config(qualifiers = "w344dp-h882dp-nowidecg-lowdr-xhdpi")
    fun foldingAndUnfoldingKeepTheDocumentTheUndoHistoryAndTheSelection() {
        val controller = window()
        val activity = controller.get()
        val model = controller.model
        model.turn(Turn.RIGHT)
        waitFor("the turn") { model.ui.value.run { canUndo && !busy } }
        model.selectAll()
        waitFor("the selection") { model.ui.value.selectionPresent }
        val document = model.canvas.image?.document
        val selection = model.canvas.selection

        for (screen in listOf("w884dp-h1104dp-widecg-highdr-hdpi", "w344dp-h882dp-nowidecg-lowdr-xhdpi", "w884dp-h1104dp-widecg-highdr-hdpi")) {
            RuntimeEnvironment.setQualifiers(screen)
            controller.configurationChange(RuntimeEnvironment.getApplication().resources.configuration)
            rule.waitForIdle()
            assertSame("$screen: the activity", activity, controller.get())
            assertSame("$screen: the document", document, model.canvas.image?.document)
            assertSame("$screen: the selection", selection, model.canvas.selection)
            assertEquals("$screen: options pane", screen.startsWith("w884"), shown("options-pane"))
        }
        model.undo()
        waitFor("undo") { model.ui.value.run { canRedo && !canUndo && !busy } }
    }

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test
    @Config(qualifiers = "w1000dp-h900dp-mdpi")
    fun aNewWindowGetsThePickedImageInItsOwnTask() {
        val activity = window().get()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Open in new window").performClick()
        rule.waitForIdle()
        val request = shadowOf(activity).nextStartedActivityForResult
        val picked = Uri.parse("content://test/second")
        val result = ActivityResult(android.app.Activity.RESULT_OK, Intent().setData(picked))
        shadowOf(activity).receiveResult(request.intent, result.resultCode, result.data)
        rule.waitForIdle()

        val started = shadowOf(activity).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals(picked, started.data)
        val flags = Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
        assertEquals(flags, started.flags and flags)
    }

    @Test
    fun windowsShareOneMemoryBudget() {
        val memory = ActivityManager.MemoryInfo().apply { totalMem = 16L shl 30 }
        shadowOf(app.getSystemService(ActivityManager::class.java)).setMemoryInfo(memory)
        val first = window()
        val alone = first.model.canvas.image!!.limits.pixels
        val second = window()
        assertEquals("less the image of the first window", alone - 400 * 300, second.model.canvas.image!!.limits.pixels)
        first.get().finish()
        first.pause().stop().destroy()
        second.get().finish()
        second.pause().stop().destroy()
        assertEquals("closed windows hold nothing", alone, window().model.canvas.image!!.limits.pixels)
    }

    @Test
    fun aNarrowPhoneWindowOffersNoSecondWindow() {
        window()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Open image").assertExists()
        rule.onNodeWithText("Open in new window").assertDoesNotExist()
    }

    @Test
    fun windowsFollowEachOthersSettings() {
        val store = testStore()
        runBlocking { store.save(ToolSettings(tolerance = 50)) }
        val a = testModel(store = store)
        val b = testModel(store = store)
        waitFor("the stored settings") { listOf(a, b).all { it.ui.value.settings.tolerance == 50 } }

        for (hardness in listOf(0.1f, 0.2f, 0.3f)) a.changeSettings(a.ui.value.settings.copy(hardness = hardness))
        waitFor("a to b") { b.ui.value.settings.hardness == 0.3f }
        b.changeSettings(b.ui.value.settings.copy(opacity = 0.4f))
        val both = ToolSettings(tolerance = 50, hardness = 0.3f, opacity = 0.4f)
        waitFor("b to a") { a.ui.value.settings == both }
        waitFor("saved") { runBlocking { store.load() } == both }
        assertEquals(both, b.ui.value.settings)
    }

    @Test
    fun aCropFrameIsKeptWhenAnotherWindowChoosesARatio() {
        val store = testStore()
        runBlocking { store.save(ToolSettings(tolerance = 50)) }
        val a = testModel(store = store)
        val b = testModel(store = store)
        waitFor("the stored settings") { listOf(a, b).all { it.ui.value.settings.tolerance == 50 } }
        b.canvas.show(testImage())
        b.selectTool(Tool.CROP)
        val frame = LRect(10.0, 20.0, 100.0, 50.0)
        b.canvas.crop = frame

        a.changeSettings(a.ui.value.settings.copy(cropRatio = CropRatio.R1_1, tolerance = 60))
        waitFor("a to b") { b.ui.value.settings.tolerance == 60 }
        assertEquals(frame, b.canvas.crop)
        assertEquals(CropRatio.FREE, b.ui.value.settings.cropRatio)
        assertEquals(CropRatio.R1_1, a.ui.value.settings.cropRatio)
    }

    @Test
    fun aBrushSizeStoredInPixelsIsReadAsDp() = runBlocking {
        val file = File.createTempFile("settings", ".preferences_pb").apply { delete() }
        val data = PreferenceDataStoreFactory.create { file }
        data.edit { it[floatPreferencesKey("size_screen")] = 90f }
        val store = ToolSettingsStore(data, density = 3f)
        assertEquals(30f, store.load().sizeScreen)
        store.save(store.load().copy(sizeScreen = 45f))
        assertEquals(45f, store.load().sizeScreen)
    }
}
