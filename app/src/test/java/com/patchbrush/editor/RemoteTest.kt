package com.patchbrush.editor

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import core.Point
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
import org.robolectric.shadow.api.Shadow

/** The window is as large as a TV shows it: 960 x 540 dp. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-television-mdpi", shadows = [ShadowRemote::class])
class RemoteTest {
    init {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val model = testModel()
    private val canvas get() = model.canvas
    private val ui get() = model.ui.value

    private fun show(tool: Tool, layout: EditorLayout = EditorLayout.EXPANDED, image: EditorImage? = testImage()) {
        image?.let(canvas::show)
        model.selectTool(tool)
        rule.setContent {
            val state by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(960.dp, 540.dp).testTag("window")) {
                    EditorShell(state, canvas, model, layout, EditorActions(
                        selectTool = model::selectTool, changeSettings = model::changeSettings, undo = model::undo, redo = model::redo,
                        cancelFill = model::cancelFill, deselect = model::deselect, applyCrop = model::applyCrop, cancelCrop = model::resetCrop,
                        nudgeLayer = model::nudgeLayer, endNudge = model::endNudge, messageShown = model::messageShown,
                    ))
                }
            }
        }
        rule.waitForIdle()
    }

    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun send(action: Int, code: Int, repeat: Int = 0) {
        val now = SystemClock.uptimeMillis()
        val event = KeyEvent(now, now, action, code, repeat)
        shadowOf(event as InputEvent).setDevice(Shadow.newInstanceOf(InputDevice::class.java))
        // A menu or a dialog has a window of its own, which gets the keys.
        rule.runOnUiThread { WindowInspector.getGlobalWindowViews().last().dispatchKeyEvent(event) }
    }

    /** Held for `repeats` key repeats. */
    private fun press(code: Int, repeats: Int = 0) {
        for (i in 0..repeats) send(KeyEvent.ACTION_DOWN, code, i)
        send(KeyEvent.ACTION_UP, code)
        rule.waitForIdle()
    }

    private fun ok(repeats: Int = 0) = press(KeyEvent.KEYCODE_DPAD_CENTER, repeats)

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private val window = hasAnyAncestor(hasTestTag("window"))
    private val canFocus = isEnabled() and SemanticsMatcher("can take the focus") { SemanticsActions.RequestFocus in it.config }

    private fun nodes(matcher: SemanticsMatcher) = rule.onAllNodes(matcher).fetchSemanticsNodes()

    private fun SemanticsNode.name() = listOfNotNull(
        config.getOrNull(SemanticsProperties.TestTag),
        config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
        config.getOrNull(SemanticsProperties.Text)?.joinToString(),
    ).joinToString(" ") + " #$id"

    private fun reached(start: Int, next: Map<Int, Set<Int>>): Set<Int> {
        val seen = mutableSetOf(start)
        val open = ArrayDeque(seen)
        while (open.isNotEmpty()) next[open.removeFirst()].orEmpty().forEach { if (seen.add(it)) open.add(it) }
        return seen
    }

    /** The controls in `area` that arrow presses do not lead to from the one that has the focus, or not back to it. */
    private fun unreachable(area: SemanticsMatcher): List<String> {
        val controls = area and canFocus
        val start = nodes(controls and isFocused()).single().id
        val steps = nodes(controls).associate { node ->
            node.id to ARROWS.flatMap { arrow ->
                rule.runOnUiThread { node.config[SemanticsActions.RequestFocus].action!!() }
                rule.waitForIdle()
                press(arrow)
                nodes(controls and isFocused()).map { it.id }
            }.toSet()
        }
        val back = steps.entries.flatMap { (from, to) -> to.map { it to from } }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        val fine = reached(start, steps) intersect reached(start, back)
        return nodes(controls).filter { it.id !in fine }.map { it.name() }
    }

    private fun unreachableByTool() = Tool.entries.associateWith { tool ->
        rule.onNodeWithTag("canvas").requestFocus()
        model.selectTool(tool)
        rule.waitForIdle()
        unreachable(window)
    }.filterValues { it.isNotEmpty() }

    private val none = emptyMap<Tool, List<String>>()

    @Test
    fun theArrowsReachAndLeaveEveryControlOfEveryTool() {
        show(Tool.PAN)
        assertEquals(none, unreachableByTool())
    }

    @Test
    @Config(qualifiers = "w480dp-h800dp-television-mdpi")
    fun theArrowsReachAndLeaveEveryControlInANarrowWindow() {
        show(Tool.PAN, EditorLayout.COMPACT)
        assertEquals(none, unreachableByTool())
    }

    @Test
    fun theArrowsReachUndoInTheMessageAfterAFillAndOkPressesIt() {
        show(Tool.HEAL)
        fillMiddle(model, ::waitUntil)
        waitUntil { nodes(undoInMessage).isNotEmpty() }
        val undo = rule.onNode(undoInMessage)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        undo.assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_UP)
        rule.onNodeWithTag("canvas").assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        ok()
        waitUntil { ui.canRedo && !ui.canUndo && !ui.busy }
        rule.waitUntil(5_000) { nodes(undoInMessage).isEmpty() }
        rule.onNodeWithTag("canvas").assertIsFocused()
    }

    @Test
    fun theArrowsReachTheButtonThatOpensAnImage() {
        show(Tool.BRUSH, image = null)
        assertEquals(emptyList<String>(), unreachable(window))
    }

    @Test
    fun theArrowsReachEverythingInTheSaveMenuAndTheColorDialog() {
        show(Tool.BRUSH)
        rule.onNodeWithContentDescription("More options").requestFocus()
        ok()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(emptyList<String>(), unreachable(hasAnyAncestor(isPopup())))
        press(KeyEvent.KEYCODE_ESCAPE)
        rule.onNodeWithText("Other color", substring = true).requestFocus()
        ok()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(emptyList<String>(), unreachable(hasAnyAncestor(isDialog())))
    }

    @Test
    fun theArrowsAlongASliderChangeItAndTheOthersLeaveIt() {
        show(Tool.BRUSH)
        val hardness = rule.onNodeWithContentDescription("Hardness")
        hardness.requestFocus()
        val before = ui.settings
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("${ui.settings.hardness}", ui.settings.hardness < before.hardness)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(before.hardness, ui.settings.hardness, 0.001f)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        hardness.assertIsNotFocused()
        assertEquals(before.hardness, ui.settings.hardness, 0.001f)

        val size = rule.onNodeWithContentDescription("Brush size")
        size.requestFocus()
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("${ui.settings.size}", ui.settings.size > before.size)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(before.size, ui.settings.size, 0.5f)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithTag("canvas").assertIsFocused()
    }

    @Test
    fun okCancelsARunningFill() {
        show(Tool.HEAL)
        ok()
        ok()
        press(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 5)
        ok()
        waitUntil { ui.progress != null }
        back()
        press(KeyEvent.KEYCODE_DPAD_UP)
        rule.onNode(isFocused()).assertTextEquals("Cancel")
        ok()
        waitUntil { !ui.busy }
        assertFalse(ui.canUndo)
    }

    @Test
    fun theBrushPaintsALineThatIsOneStep() {
        show(Tool.BRUSH)
        val before = canvas.image!!.pixels()
        ok()
        press(KeyEvent.KEYCODE_DPAD_LEFT, repeats = 5)
        assertFalse("moving alone paints nothing", ui.canUndo)
        val from = canvas.pointer!!
        ok()
        press(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 10)
        ok()
        waitUntil { ui.canUndo && !ui.busy }
        assertTrue(canvas.pointer!!.x > from.x)
        assertFalse(before.contentEquals(canvas.image!!.pixels()))
        model.undo()
        waitUntil { !ui.busy }
        assertArrayEquals(before, canvas.image!!.pixels())
        assertFalse(ui.canUndo)
    }

    @Test
    fun backTakesTheStrokeBackThenEndsThePointerThenFreesTheArrows() {
        show(Tool.HEAL)
        ok()
        ok()
        press(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 5)
        assertNotNull(canvas.stroke)
        back()
        assertNull(canvas.stroke)
        assertNotNull(canvas.pointer)
        back()
        assertNull(canvas.pointer)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithTag("canvas").assertIsNotFocused()
        assertFalse(ui.busy)
    }

    @Test
    fun escOnAKeyboardAlsoLiftsThePointer() {
        show(Tool.HEAL)
        ok()
        ok()
        press(KeyEvent.KEYCODE_ESCAPE)
        assertNull(canvas.stroke)
        assertFalse(canvas.pointerDown)
        assertFalse(canvas.touched)
        assertNotNull(canvas.pointer)
    }

    @Test
    fun theSelectionToolsSelect() {
        show(Tool.RECTANGLE)
        ok()
        for (tool in listOf(Tool.RECTANGLE, Tool.LASSO, Tool.WAND)) {
            model.selectTool(tool)
            rule.waitForIdle()
            ok()
            if (tool != Tool.WAND) {
                press(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 10)
                press(KeyEvent.KEYCODE_DPAD_DOWN, repeats = 10)
                ok()
            }
            waitUntil { ui.selectionPresent && !ui.busy }
            assertFalse(canvas.pointerDown)
            model.deselect()
            waitUntil { !ui.selectionPresent }
        }
    }

    @Test
    fun aCornerOfTheCropFrameCanBeDragged() {
        show(Tool.CROP)
        ok()
        val corner = canvas.view.toScreen(Point(0.0, 0.0))
        while (canvas.pointer!!.x > corner.x + 10) press(KeyEvent.KEYCODE_DPAD_LEFT)
        while (canvas.pointer!!.y > corner.y + 10) press(KeyEvent.KEYCODE_DPAD_UP)
        ok()
        press(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 10)
        press(KeyEvent.KEYCODE_DPAD_DOWN, repeats = 10)
        ok()
        val crop = canvas.crop!!
        assertTrue("$crop", crop.x > 0 && crop.y > 0)
        assertEquals(400.0, crop.x + crop.w, 1e-6)
        assertEquals(300.0, crop.y + crop.h, 1e-6)
    }

    @Test
    fun theLayerMovesWithThePointer() {
        show(Tool.MOVE)
        ok()
        ok()
        press(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 10)
        ok()
        waitUntil { ui.canUndo && !ui.busy }
        val place = canvas.image!!.document.active.place
        assertTrue("$place", place.x > 0)
        assertEquals(0.0, place.y, 0.0)
    }

    @Test
    fun onePressSetsTheCloneSourceAndTheNextStartsAStroke() {
        show(Tool.CLONE)
        model.setCloneSource(true)
        rule.waitForIdle()
        ok()
        ok()
        assertNotNull(canvas.cloneSource)
        assertFalse(canvas.pointerDown)
        press(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 10)
        ok()
        assertTrue(canvas.pointerDown)
    }

    @Test
    fun theArrowsMoveTheImageWithThePanToolAndPushItAtTheEdge() {
        show(Tool.PAN)
        ok()
        ok()
        assertEquals(1.0, canvas.view.scale, 1e-6)
        canvas.zoomBy(8f)
        val start = canvas.view
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(canvas.view.tx < start.tx)
        model.selectTool(Tool.BRUSH)
        rule.waitForIdle()
        val panned = canvas.view
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals(panned, canvas.view)
        press(KeyEvent.KEYCODE_DPAD_LEFT, repeats = 60)
        assertEquals(0f, canvas.pointer!!.x)
        assertTrue(canvas.view.tx > panned.tx)
    }

    @Test
    fun aHeldOkOpensTheMenuAndItsReleaseChoosesNothing() {
        show(Tool.BRUSH)
        ok()
        val scale = canvas.view.scale
        ok(repeats = 5)
        rule.onNodeWithTag("canvas-menu").assertExists()
        assertFalse(canvas.pointerDown)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(emptyList<String>(), unreachable(hasAnyAncestor(hasTestTag("canvas-menu"))))
        rule.onNodeWithText("Zoom in").requestFocus()
        ok()
        ok()
        assertEquals(scale * ZOOM_STEP * ZOOM_STEP, canvas.view.scale, 1e-4)
        rule.onNodeWithTag("canvas-menu").assertExists()
    }

    @Test
    fun aRemoteWithoutADeviceOfItsOwnAlsoLeavesTheCanvas() {
        show(Tool.MOVE)
        val now = SystemClock.uptimeMillis()
        rule.runOnUiThread { rule.activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, 0)) }
        rule.waitForIdle()
        assertNull(canvas.movedTo)
        rule.onNodeWithTag("canvas").assertIsNotFocused()
    }

    @Test
    fun theHintSaysWhatTheKeysDo() {
        show(Tool.BRUSH)
        rule.onNodeWithText("Press OK to work on the image").assertExists()
        ok()
        rule.activity.draw(rule.onNodeWithTag("window")).saveScreenshot("tv-pointer")
        rule.onNodeWithText("OK: use the tool", substring = true).assertExists()
        ok()
        rule.onNodeWithText("OK: finish", substring = true).assertExists()
    }

    private companion object {
        val ARROWS = listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)
    }
}
