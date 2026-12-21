package com.patchbrush.editor

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import core.Point
import org.junit.Assert.assertArrayEquals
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

/** [testImage] is 400 x 300 with squares of 20 px in two colours. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h1000dp-mdpi")
class SelectionToolsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val model = testModel(PatchMatchInpainter())
    private val canvas get() = model.canvas
    private val image = testImage()

    private fun show(tool: Tool) {
        canvas.show(image)
        model.selectTool(tool)
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(400.dp, 800.dp).testTag("window")) {
                    EditorShell(ui, canvas, model, EditorLayout.COMPACT, EditorActions(
                        changeSettings = model::changeSettings, undo = model::undo,
                        fillSelection = model::fillSelection, deselect = model::deselect, setSelectionMode = model::setSelectionMode,
                        clearSelection = model::clearSelection, invertSelection = model::invertSelection, selectAll = model::selectAll,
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

    private fun at(x: Int, y: Int) = canvas.view.toScreen(Point(x.toDouble(), y.toDouble())).let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun node() = rule.onNodeWithTag("canvas")

    private fun tap(x: Int, y: Int) = node().performTouchInput { advanceEventTime(1_000); click(at(x, y)) }

    private fun drag(x0: Int, y0: Int, x1: Int, y1: Int) = node().performTouchInput { down(at(x0, y0)); moveTo(at(x1, y1)); up() }

    private fun selectedPixels(): Int = canvas.selection?.mask?.count { it.toInt() != 0 } ?: 0

    private fun awaitSelection() = waitUntil { model.ui.value.selectionPresent }

    private fun selects(x: Int, y: Int) = canvas.selection!!.mask[y * 400 + x].toInt() == 1

    @Test
    fun wandSelectsOneSquareAndTheModesCombineIt() {
        show(Tool.WAND)
        tap(50, 50)
        awaitSelection()
        assertEquals(400, selectedPixels())
        assertTrue(selects(40, 40) && selects(59, 59) && !selects(60, 59))

        rule.onNodeWithText("Add").performClick()
        tap(90, 50)
        awaitSelection()
        assertEquals(800, selectedPixels())

        rule.onNodeWithText("Subtract").performClick()
        tap(50, 50)
        awaitSelection()
        assertEquals(400, selectedPixels())
        assertTrue(selects(90, 50) && !selects(50, 50))

        rule.onNodeWithText("Replace").performClick()
        tap(130, 50)
        awaitSelection()
        assertEquals(400, selectedPixels())
        assertTrue(selects(130, 50))
    }

    @Test
    fun theStoredToleranceDecidesHowFarTheWandGoes() {
        show(Tool.WAND)
        model.changeSettings(ToolSettings(tolerance = 255))
        tap(50, 50)
        awaitSelection()
        assertEquals(400 * 300, selectedPixels())
    }

    @Test
    fun lassoSelectsTheDrawnTriangle() {
        show(Tool.LASSO)
        node().performTouchInput { down(at(100, 100)); moveTo(at(200, 100)); moveTo(at(100, 200)); up() }
        awaitSelection()
        assertEquals(5000, selectedPixels(), 150)
        assertTrue(selects(120, 120) && !selects(180, 180))
        rule.onNodeWithText("Subtract").performClick()
        node().performTouchInput { down(at(90, 90)); moveTo(at(210, 90)); moveTo(at(210, 150)); moveTo(at(90, 150)); up() }
        awaitSelection()
        assertTrue(!selects(120, 120) && selects(110, 170))
        rule.onNodeWithText("Add").performClick()
        node().performTouchInput { down(at(300, 200)); moveTo(at(350, 200)); moveTo(at(300, 250)); up() }
        awaitSelection()
        assertTrue(selects(310, 210) && selects(110, 170))
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("$actual is not within $tolerance of $expected", actual in expected - tolerance..expected + tolerance)

    @Test
    fun rectanglesAddWithShiftAndSubtractWithAlt() {
        show(Tool.RECTANGLE)
        fun mouseDrag(key: Key?, x0: Int, y0: Int, x1: Int, y1: Int) = node().performMultiModalInput {
            key { if (key != null) keyDown(key) }
            mouse { moveTo(at(x0, y0)); press(); moveTo(at(x1, y1)); release() }
            key { if (key != null) keyUp(key) }
        }
        mouseDrag(null, 100, 100, 140, 140)
        awaitSelection()
        assertTrue(selects(120, 120))
        mouseDrag(Key.ShiftLeft, 200, 100, 240, 140)
        awaitSelection()
        assertTrue(selects(120, 120) && selects(220, 120))
        mouseDrag(Key.AltLeft, 90, 90, 130, 150)
        awaitSelection()
        assertTrue(!selects(120, 120) && selects(135, 120) && selects(220, 120))
        rule.onNodeWithText("Add").performClick()
        tap(300, 200)
        awaitSelection()
        assertTrue("a tap adds nothing and removes nothing", selects(220, 120))
        rule.onNodeWithText("Replace").performClick()
        tap(300, 200)
        waitUntil { canvas.dragged == null }
        assertNull("a tap in Replace removes the selection", canvas.selection)
    }

    /** On one pixel the background work can end before the call that started it returns. */
    @Test
    fun aSelectionThatIsReadyAtOnceCanBeFilled() {
        canvas.show(testImage(1, 1))
        repeat(3_000) {
            rule.runOnUiThread { model.selectAll() }
            waitUntil { canvas.selection != null }
            assertTrue("selection $it", model.ui.value.selectionPresent)
        }
    }

    @Test
    fun quickAdditionsAreAllKept() {
        show(Tool.RECTANGLE)
        model.setSelectionMode(core.mask.MaskOp.ADD)
        rule.runOnUiThread {
            for (x in listOf(20, 120, 220)) {
                val from = at(x, 40)
                val to = at(x + 40, 80)
                model.down(from.x, from.y)
                model.up(to.x, to.y)
            }
        }
        awaitSelection()
        assertTrue(selects(40, 60) && selects(140, 60) && selects(240, 60) && !selects(100, 60))
    }

    @Test
    fun invertAllAndClear() {
        show(Tool.RECTANGLE)
        rule.onNodeWithText("Erase to transparent").assertIsNotEnabled()
        rule.onNodeWithText("All").performClick()
        awaitSelection()
        assertEquals(400 * 300, selectedPixels())
        rule.onNodeWithText("Invert").performClick()
        waitUntil { canvas.selection == null }
        drag(100, 100, 200, 200)
        awaitSelection()
        val inside = selectedPixels()
        rule.onNodeWithText("Invert").performClick()
        awaitSelection()
        assertEquals(400 * 300 - inside, selectedPixels())

        val before = image.pixels()
        val mask = canvas.selection!!.mask
        rule.onNodeWithText("Erase to transparent").performClick()
        waitUntil { model.ui.value.canUndo && !model.ui.value.busy }
        val after = image.pixels()
        for (i in after.indices) if (after[i] != if (mask[i].toInt() != 0) 0 else before[i]) throw AssertionError("pixel $i is ${after[i]}")
        model.undo()
        waitUntil { !model.ui.value.busy }
        assertArrayEquals(before, image.pixels())
        assertFalse(model.ui.value.canUndo)
    }

    @Test
    fun eachFillOfTheSameSelectionDiffersAndIsItsOwnStep() {
        show(Tool.RECTANGLE)
        // Noise: on a regular pattern every seed finds the same perfect match.
        val noise = IntArray(400 * 300) { 0xFF000000.toInt() or (java.util.Random(it.toLong()).nextInt() and 0xFFFFFF) }
        image.bitmap.setPixels(noise, 0, 400, 0, 0, 400, 300)
        drag(150, 120, 200, 170)
        awaitSelection()
        val states = mutableListOf(image.pixels())
        repeat(2) {
            val mark = image.document.historyMark()
            rule.onNodeWithText("Remove object").performClick()
            waitUntil { image.document.historyMark() != mark && !model.ui.value.busy }
            states.add(image.pixels())
        }
        assertFalse("the second result differs", states[1].contentEquals(states[2]))
        for (i in 1 downTo 0) {
            model.undo()
            waitUntil { !model.ui.value.busy }
            assertArrayEquals(states[i], image.pixels())
        }
    }
}
