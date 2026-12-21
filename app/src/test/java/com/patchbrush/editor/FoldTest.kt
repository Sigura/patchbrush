package com.patchbrush.editor

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.window.layout.FoldingFeature
import androidx.window.layout.FoldingFeature.Orientation.Companion.HORIZONTAL
import androidx.window.layout.FoldingFeature.Orientation.Companion.VERTICAL
import androidx.window.layout.WindowLayoutInfo
import androidx.window.testing.layout.FoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** The hinge is 20 px wide in the middle of the window. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w884dp-h1104dp-mdpi")
class FoldTest {
    @get:Rule(order = 0)
    val postures = WindowLayoutInfoPublisherRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val model = testModel()
    private val canvas get() = model.canvas
    private val ui get() = model.ui.value

    private fun show(tool: Tool) {
        canvas.show(testImage())
        model.selectTool(tool)
        rule.setContent { EditorScreen(model, onSaved = {}, onNewWindow = {}, onExit = {}) }
        rule.waitForIdle()
    }

    private fun fold(orientation: FoldingFeature.Orientation, center: Int = -1) {
        postures.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(FoldingFeature(rule.activity, center, size = 20, orientation = orientation))))
        rule.waitForIdle()
    }

    private fun unfold() {
        postures.overrideWindowLayoutInfo(WindowLayoutInfo(emptyList()))
        rule.waitForIdle()
    }

    private fun pass(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        rule.waitForIdle()
    }

    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun controls() = rule.onAllNodes(hasClickAction() or SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        .fetchSemanticsNodes().map { it.boundsInRoot }.filter { !it.isEmpty }

    private fun assertTabletop() {
        assertTrue("canvas ${bounds("canvas")}", bounds("canvas").bottom <= 542f && bounds("canvas").height > 400f)
        for (tag in listOf("tool-${Tool.HEAL}", "options-pane", "layers-pane")) assertTrue("$tag ${bounds(tag)}", bounds(tag).top >= 562f)
        assertEquals(emptyList<Rect>(), controls().filter { it.top < 562f && it.bottom > 542f })
    }

    @Test
    fun tabletopKeepsTheCanvasAboveTheHingeAndTheControlsBelowIt() {
        show(Tool.BRUSH)
        assertTrue("flat", bounds("canvas").bottom > 1000f)
        fold(HORIZONTAL)
        assertTabletop()
        unfold()
        assertTrue("flat again", bounds("canvas").bottom > 1000f)
    }

    @Test
    @Config(qualifiers = "w400dp-h1104dp-mdpi")
    fun tabletopOfAFlipPhonePutsTheLayersBelowTheOptions() {
        show(Tool.BRUSH)
        fold(HORIZONTAL)
        assertTrue(bounds("canvas").bottom <= 542f)
        assertTrue(bounds("options-pane").top >= 562f)
        assertFalse(shown("layers-pane"))
        assertEquals(emptyList<Rect>(), controls().filter { it.top < 562f && it.bottom > 542f })
    }

    @Test
    fun bookKeepsTheCanvasLeftOfTheHingeAndTheOptionsRightOfIt() {
        show(Tool.BRUSH)
        fold(VERTICAL)
        assertTrue("canvas ${bounds("canvas")}", bounds("canvas").right <= 432f && bounds("canvas").width > 300f)
        assertTrue("options ${bounds("options-pane")}", bounds("options-pane").left >= 452f && bounds("options-pane").right <= 884f)
        assertEquals(emptyList<Rect>(), controls().filter { it.left < 452f && it.right > 432f })
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w884dp-h1104dp-mdpi")
    fun bookFollowsTheHingeInAMirroredLayout() {
        show(Tool.BRUSH)
        fold(VERTICAL, center = 400)
        assertTrue("options ${bounds("options-pane")}", bounds("options-pane").right <= 390f)
        assertTrue("canvas ${bounds("canvas")}", bounds("canvas").left >= 410f)
    }

    @Test
    fun foldingDuringAFillKeepsItRunning() {
        show(Tool.HEAL)
        model.startArea()
        model.fillArea {}
        waitUntil { ui.progress != null }
        pass(300)
        fold(HORIZONTAL)
        assertTabletop()
        assertTrue("still running", ui.busy && shown("fill-progress"))
        pass(200)
        unfold()
        assertTrue("still running", ui.busy && shown("fill-progress"))
        waitUntil {
            pass(100)
            ui.canUndo && !ui.busy
        }
    }

    @Test
    fun foldingDuringAStrokeKeepsIt() {
        show(Tool.BRUSH)
        val image = canvas.image
        val node = rule.onNodeWithTag("canvas")
        node.performTouchInput { down(center); moveBy(Offset(60f, 0f)) }
        assertTrue(canvas.touched)
        fold(HORIZONTAL)
        assertTrue("the stroke goes on", canvas.touched)
        node.performTouchInput { moveTo(center); moveBy(Offset(-60f, 0f)); up() }
        waitUntil { ui.canUndo && !ui.busy }
        assertTrue(image === canvas.image)
        model.undo()
        waitUntil { ui.canRedo && !ui.canUndo && !ui.busy }
    }

    @Test
    @Config(qualifiers = "w360dp-h300dp-mdpi")
    fun onACoverScreenTheOptionStripIsBehindAButton() {
        show(Tool.BRUSH)
        val size = bounds("canvas")
        assertTrue("canvas $size", size.height >= 150f)
        rule.onNodeWithContentDescription("Layers").assertDoesNotExist()
        rule.onNodeWithContentDescription("Show tool options").performClick()
        rule.onNodeWithContentDescription("Layers").assertExists()
        rule.onNodeWithContentDescription("Hardness").assertExists()
        assertEquals("the canvas keeps its size", size, bounds("canvas"))
        for (c in controls()) assertTrue("$c", c.bottom <= 300f)
        rule.onNodeWithContentDescription("Hide tool options").performClick()
        rule.onNodeWithContentDescription("Layers").assertDoesNotExist()
    }
}
