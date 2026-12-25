package com.patchbrush.editor

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.rightClick
import core.Point
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.shadows.ShadowMotionEvent
import kotlin.math.pow

/** Robolectric creates every event without a classification. */
@Implements(MotionEvent::class)
class ShadowTrackpadGesture : ShadowMotionEvent() {
    @Implementation
    fun getClassification() = gesture

    companion object {
        var gesture = MotionEvent.CLASSIFICATION_NONE
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp-mdpi", shadows = [ShadowTrackpadGesture::class])
class MouseAndTrackpadTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val store = testStore().also { runBlocking { it.save(ToolSettings(tolerance = 50, pickOnSelect = false)) } }
    private val model = testModel(store = store)
    private val canvas get() = model.canvas
    private val image = testImage()
    private var pasted = 0

    private fun show(tool: Tool) {
        waitUntil { model.ui.value.settings.tolerance == 50 }
        canvas.show(image)
        model.selectTool(tool)
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                EditorShell(ui, canvas, model, EditorLayout.COMPACT, EditorActions(
                    selectTool = model::selectTool, undo = model::undo, redo = model::redo, pasteLayer = { pasted++ },
                    fillSelection = model::fillSelection, clearSelection = model::clearSelection,
                    invertSelection = model::invertSelection, deselect = model::deselect,
                ))
            }
        }
        rule.waitForIdle()
    }

    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun node() = rule.onNodeWithTag("canvas")

    private fun at(x: Double, y: Double) = canvas.view.toScreen(Point(x, y)).let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun menuItem(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(hasTestTag("canvas-menu")))

    @Test
    fun rightClickOpensAMenuAtThePointerAndDrawsNothing() {
        show(Tool.BRUSH)
        val pointer = at(150.0, 100.0)
        node().performMouseInput { rightClick(pointer) }
        menuItem("Undo").assertIsNotEnabled()
        menuItem("Redo").assertIsNotEnabled()
        for (text in listOf("Remove object", "Erase to transparent", "Invert", "Deselect")) menuItem(text).assertDoesNotExist()
        val shown = rule.onNodeWithTag("canvas-menu").fetchSemanticsNode().positionOnScreen
        val expected = node().fetchSemanticsNode().positionOnScreen + pointer
        assertEquals(expected.x, shown.x, 2f)
        assertEquals(expected.y, shown.y, 16f)

        menuItem("Paste as layer").performClick()
        assertEquals(1, pasted)
        rule.onNodeWithTag("canvas-menu").assertDoesNotExist()
        assertFalse(model.ui.value.canUndo)
        assertNull(canvas.stroke)
    }

    @Test
    fun theMenuUndoesRedoesAndActsOnTheSelection() {
        show(Tool.RECTANGLE)
        val before = image.pixels()
        node().performMouseInput { moveTo(at(100.0, 100.0)); press(); moveTo(at(200.0, 200.0)); release() }
        waitUntil { model.ui.value.selectionPresent }

        node().performMouseInput { rightClick(at(150.0, 150.0)) }
        menuItem("Remove object").assertIsEnabled()
        for ((text, keys) in mapOf(
            "Undo" to "Ctrl+Z", "Redo" to "Ctrl+Shift+Z", "Remove object" to "Shift+Backspace", "Erase to transparent" to "Delete",
            "Invert" to "Ctrl+Shift+I", "Deselect" to "Ctrl+D",
        )) menuItem(text).assert(hasText(keys))
        menuItem("Erase to transparent").performClick()
        waitUntil { model.ui.value.run { canUndo && !busy } }
        val cleared = image.pixels()
        assertEquals(0, cleared[150 * 400 + 150])

        node().performMouseInput { rightClick(at(150.0, 150.0)) }
        menuItem("Undo").performClick()
        waitUntil { model.ui.value.run { canRedo && !busy } }
        assertArrayEquals(before, image.pixels())

        node().performMouseInput { rightClick(at(150.0, 150.0)) }
        menuItem("Redo").performClick()
        waitUntil { model.ui.value.run { canUndo && !busy } }
        assertArrayEquals(cleared, image.pixels())

        node().performMouseInput { rightClick(at(150.0, 150.0)) }
        menuItem("Invert").performClick()
        waitUntil { model.ui.value.selectionPresent }
        assertEquals(0, canvas.selection!!.mask[150 * 400 + 150].toInt())
        assertEquals(1, canvas.selection!!.mask[20 * 400 + 20].toInt())

        node().performMouseInput { rightClick(at(150.0, 150.0)) }
        menuItem("Deselect").performClick()
        assertNull(canvas.selection)
    }

    @Test
    fun shiftWheelPansSidewaysOnly() {
        show(Tool.BRUSH)
        val start = canvas.view
        node().performMultiModalInput {
            key { keyDown(Key.ShiftLeft) }
            mouse { moveTo(center); scroll(1f) }
            key { keyUp(Key.ShiftLeft) }
        }
        assertEquals(start.copy(tx = start.tx - 64), canvas.view)
    }

    @Test
    fun aFlingZoomsOneLevelAtATime() {
        show(Tool.PAN)
        val start = canvas.view.scale
        node().performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { moveTo(center); scroll(-5f) }
            key { keyUp(Key.CtrlLeft) }
        }
        assertEquals("one event", start * 1.15, canvas.view.scale, 1e-3)
        node().performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { advanceEventTime(1_000); scroll(-2f); repeat(20) { advanceEventTime(10); scroll(-2f) } }
            key { keyUp(Key.CtrlLeft) }
        }
        assertEquals("one level at once and two in 200 ms", start * 1.15.pow(4), canvas.view.scale, 1e-3)
    }

    @Test
    fun ctrlClickPicksTheColorInsteadOfPainting() {
        show(Tool.BRUSH)
        val before = image.pixels()
        node().performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { moveTo(at(10.0, 10.0)); press(); release() }
            key { keyUp(Key.CtrlLeft) }
        }
        waitUntil { model.ui.value.settings.color == before[10 * 400 + 10] }
        waitUntil { !model.ui.value.busy }
        assertFalse(model.ui.value.canUndo)
        assertArrayEquals(before, image.pixels())
    }

    @Test
    fun theCursorFollowsTheToolAndButtonsShowAHand() {
        show(Tool.LASSO)
        fun assertIcon(type: Int) {
            rule.waitForIdle()
            assertEquals(PointerIcon.getSystemIcon(rule.activity, type), composeView().pointerIcon)
        }
        for (next in listOf(Tool.LASSO, Tool.RECTANGLE, Tool.WAND)) {
            model.selectTool(next)
            rule.waitForIdle()
            node().performMouseInput { moveTo(center) }
            assertIcon(PointerIcon.TYPE_CROSSHAIR)
        }
        model.selectTool(Tool.BRUSH)
        rule.waitForIdle()
        node().performMouseInput { moveTo(center + Offset(5f, 5f)) }
        assertIcon(PointerIcon.TYPE_NULL)
        assertNotNull(canvas.cursor)
        rule.onNodeWithContentDescription("More options").performMouseInput { moveTo(center) }
        assertIcon(PointerIcon.TYPE_HAND)
    }

    private fun composeView(): View {
        fun find(v: View): View? = if (v.javaClass.simpleName == "AndroidComposeView") v else
            (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        return find(rule.activity.window.decorView)!!
    }

    @Test
    fun aTooltipNamesTheButtonUnderTheMouseAndItsKey() {
        show(Tool.PAN)
        val button = rule.onNodeWithContentDescription("Hold to compare")
        button.performMouseInput { moveTo(center) }
        rule.mainClock.advanceTimeBy(400)
        rule.onNodeWithText("Hold to compare (\\)").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(400)
        rule.onNodeWithText("Hold to compare (\\)").assertExists()
        // Compose misses the first move out of a button while its tooltip is open.
        node().performMouseInput { moveTo(center); moveBy(Offset(5f, 5f)) }
        waitUntil { rule.onAllNodesWithText("Hold to compare (\\)").fetchSemanticsNodes().isEmpty() }
    }

    /** A trackpad event as Android 14 sends it: a mouse whose pointers are fingers. Positions are on the canvas. */
    private fun trackpad(action: Int, buttons: Int = 0, gesture: Int = MotionEvent.CLASSIFICATION_NONE, fingers: List<Offset>, type: Int = MotionEvent.TOOL_TYPE_FINGER) {
        val origin = node().fetchSemanticsNode().positionInWindow
        val now = SystemClock.uptimeMillis()
        val properties = Array(fingers.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = type } }
        val coords = Array(fingers.size) { i -> MotionEvent.PointerCoords().apply { x = origin.x + fingers[i].x; y = origin.y + fingers[i].y } }
        val event = MotionEvent.obtain(
            now, now, action, fingers.size, properties, coords, 0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        rule.runOnUiThread {
            ShadowTrackpadGesture.gesture = gesture
            if (action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_HOVER_ENTER) rule.activity.dispatchGenericMotionEvent(event)
            else rule.activity.dispatchTouchEvent(event)
            ShadowTrackpadGesture.gesture = MotionEvent.CLASSIFICATION_NONE
        }
        event.recycle()
        rule.waitForIdle()
    }

    @Test
    fun aTwoFingerSwipeOnTheTrackpadPansAndDrawsNothing() {
        show(Tool.BRUSH)
        val start = canvas.view
        val swipe = MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE
        trackpad(MotionEvent.ACTION_DOWN, 0, swipe, listOf(Offset(200f, 200f)))
        trackpad(MotionEvent.ACTION_MOVE, 0, swipe, listOf(Offset(230f, 180f)))
        trackpad(MotionEvent.ACTION_UP, 0, swipe, listOf(Offset(230f, 180f)))
        assertEquals(start.copy(tx = start.tx + 30, ty = start.ty - 20), canvas.view)
        waitUntil { !model.ui.value.busy }
        assertFalse(model.ui.value.canUndo)
    }

    @Test
    fun aPinchOnTheTrackpadZoomsAndAShortOneDoesNotUndo() {
        show(Tool.RECTANGLE)
        model.setLayerVisible(0, false)
        waitUntil { model.ui.value.run { canUndo && !busy } }
        val start = canvas.view.scale
        val second = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val secondUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val pinch = MotionEvent.CLASSIFICATION_PINCH
        fun pinchTo(half: Float) {
            trackpad(MotionEvent.ACTION_DOWN, 0, pinch, listOf(Offset(150f, 200f)))
            trackpad(second, 0, pinch, listOf(Offset(150f, 200f), Offset(250f, 200f)))
            trackpad(MotionEvent.ACTION_MOVE, 0, pinch, listOf(Offset(200f - half, 200f), Offset(200f + half, 200f)))
            trackpad(secondUp, 0, pinch, listOf(Offset(200f - half, 200f), Offset(200f + half, 200f)))
            trackpad(MotionEvent.ACTION_UP, 0, pinch, listOf(Offset(200f - half, 200f)))
        }
        pinchTo(100f)
        assertEquals(start * 2, canvas.view.scale, 1e-3)
        pinchTo(51f)
        waitUntil { !model.ui.value.busy }
        assertTrue("no undo", model.ui.value.canUndo)
    }

    @Test
    fun theTrackpadPointerClicksLikeAMouse() {
        show(Tool.BRUSH)
        trackpad(MotionEvent.ACTION_HOVER_ENTER, 0, 0, listOf(Offset(200f, 200f)))
        trackpad(MotionEvent.ACTION_HOVER_MOVE, 0, 0, listOf(Offset(210f, 200f)))
        assertEquals(BrushCursor(210f, 200f, touch = false), canvas.cursor)

        trackpad(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_SECONDARY, 0, listOf(Offset(210f, 200f)))
        trackpad(MotionEvent.ACTION_UP, 0, 0, listOf(Offset(210f, 200f)))
        menuItem("Undo").assertExists()
        waitUntil { !model.ui.value.busy }
        assertFalse(model.ui.value.canUndo)
    }

    @Test
    fun aPenThatReportsTheSourceOfAMouseStillDraws() {
        show(Tool.BRUSH)
        val pen = MotionEvent.TOOL_TYPE_STYLUS
        trackpad(MotionEvent.ACTION_DOWN, fingers = listOf(Offset(200f, 200f)), type = pen)
        trackpad(MotionEvent.ACTION_MOVE, fingers = listOf(Offset(230f, 200f)), type = pen)
        trackpad(MotionEvent.ACTION_UP, fingers = listOf(Offset(230f, 200f)), type = pen)
        waitUntil { model.ui.value.run { canUndo && !busy } }
    }

    @Test
    fun rightClickWhileTheLeftButtonDrawsOpensNoMenu() {
        show(Tool.BRUSH)
        node().performMouseInput {
            moveTo(center); press(); moveBy(Offset(10f, 0f))
            press(MouseButton.Secondary); release(MouseButton.Secondary); release()
        }
        waitUntil { model.ui.value.run { canUndo && !busy } }
        rule.onNodeWithTag("canvas-menu").assertDoesNotExist()
    }
}
