package com.patchbrush.editor

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import core.Point
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** [testImage] is 400 x 300 with squares of 20 px: dark green where the column and row add up to an even number, light where not. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h1000dp-mdpi")
class PhoneUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val store = testStore(pickOnSelect = true)
    private val model = testModel(store = store)
    private val canvas get() = model.canvas
    private val image = testImage()

    private fun show(tool: Tool, layout: EditorLayout = EditorLayout.COMPACT, size: DpSize = DpSize(400.dp, 800.dp)) {
        canvas.show(image)
        model.selectTool(tool)
        // Keeps the colour: choosing one would count as the user's choice.
        model.changeSettings(model.ui.value.settings.copy(sizeMode = SizeMode.IMAGE, sizeImage = 20f, hardness = 1f))
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(size).testTag("window")) {
                    EditorShell(ui, canvas, model, layout, EditorActions(
                        selectTool = model::selectTool, changeSettings = model::changeSettings, undo = model::undo, redo = model::redo,
                        messageShown = model::messageShown, setCompact = model::setCompact, startColorPick = model::startColorPick,
                        skipColorPick = model::skipColorPick,
                    ))
                }
            }
        }
        settle()
    }

    private fun settle() {
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            !model.ui.value.busy
        }
        rule.waitForIdle()
    }

    private fun at(x: Int, y: Int) = canvas.view.toScreen(Point(x.toDouble(), y.toDouble())).let { Offset(it.x.toFloat(), it.y.toFloat()) }

    /** Picking reads the image off the main thread. */
    private fun pick(x: Int, y: Int) {
        assertTrue(model.ui.value.pickingColor)
        rule.onNodeWithTag("canvas").performTouchInput {
            advanceEventTime(1_000)
            down(at(x, y))
            up()
        }
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            !model.ui.value.pickingColor
        }
        rule.waitForIdle()
    }

    private fun stroke() {
        rule.onNodeWithTag("canvas").performTouchInput {
            advanceEventTime(1_000)
            down(at(100, 150))
            moveTo(at(200, 150))
            moveTo(at(300, 150))
            up()
        }
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.ui.value.run { canUndo && !busy }
        }
    }

    private fun topBar(): Bitmap = rule.activity.draw(rule.onNodeWithContentDescription("More options"))

    @Test
    fun brushOnAPhoneTakesItsColourFromTheFirstTap() {
        show(Tool.BRUSH)
        rule.onNodeWithTag("pick-color").assertExists()
        // The square at 30, 10 is the second one in the first row: light.
        pick(30, 10)
        assertEquals(0xFFD0E0C0.toInt(), model.ui.value.settings.color)
        assertFalse("picking is no edit", model.ui.value.canUndo)
        rule.onNodeWithTag("pick-color").assertDoesNotExist()

        stroke()
        assertEquals(0xFFD0E0C0.toInt(), image.bitmap.getPixel(110, 151))
    }

    @Test
    fun skipKeepsTheColourAndTheNextStrokePaints() {
        show(Tool.WET)
        rule.onNodeWithText("Skip").performClick()
        assertEquals(BLACK, model.ui.value.settings.color)
        stroke()
    }

    @Test
    fun choosingTheToolAgainAsksForTheColourAgainAndTheEyedropperButtonPicksToo() {
        show(Tool.BRUSH)
        pick(30, 10)
        rule.onNodeWithTag("tool-HEAL").performClick()
        rule.onNodeWithTag("tool-BRUSH").performClick()
        rule.onNodeWithTag("pick-color").assertExists()
        rule.onNodeWithText("Skip").performClick()
        rule.onNodeWithTag("tool-BRUSH").performClick()
        rule.onNodeWithTag("pick-color").assertExists()
        rule.onNodeWithText("Skip").performClick()

        rule.onNodeWithContentDescription("Pick a color from the image").performClick()
        pick(10, 10)
        assertEquals(0xFF30A040.toInt(), model.ui.value.settings.color)
        assertFalse(model.ui.value.canUndo)
    }

    @Test
    fun aWideWindowAsksForTheColourToo() {
        show(Tool.BRUSH, EditorLayout.EXPANDED, DpSize(1280.dp, 800.dp))
        rule.onNodeWithTag("pick-color").assertExists()
    }

    @Test
    fun withTheSwitchOffTheBrushPaintsAtOnce() {
        show(Tool.BRUSH, EditorLayout.EXPANDED, DpSize(1280.dp, 800.dp))
        model.changeSettings(model.ui.value.settings.copy(pickOnSelect = false))
        settle()
        rule.onNodeWithTag("pick-color").assertDoesNotExist()
        rule.onNodeWithTag("tool-HEAL").performClick()
        rule.onNodeWithTag("tool-BRUSH").performClick()
        rule.onNodeWithTag("pick-color").assertDoesNotExist()
        stroke()
        assertEquals(BLACK, image.bitmap.getPixel(110, 150))
    }

    @Test
    fun theBarsFadeWhileDrawingAndComeBackAfter() {
        show(Tool.ERASER)
        val before = topBar()
        rule.onNodeWithTag("canvas").performTouchInput {
            advanceEventTime(1_000)
            down(at(100, 150))
            moveTo(at(200, 150))
            moveTo(at(250, 150))
        }
        rule.waitForIdle()
        assertTrue(canvas.drawing)
        assertFalse("hidden while drawing", topBar().sameAs(before))
        rule.onNodeWithTag("canvas").performTouchInput { up() }
        settle()
        assertTrue("back after the finger is lifted", topBar().sameAs(before))
    }

    @Test
    fun fourFingersShowOnlyTheImageAndBackLeaves() {
        show(Tool.HEAL)
        val fit = canvas.view
        rule.onNodeWithTag("canvas").performTouchInput {
            advanceEventTime(1_000)
            for (i in 0 until 4) down(i, center + Offset(i * 40f, 0f))
            for (i in 0 until 4) up(i)
        }
        settle()
        assertTrue(canvas.fullScreen)
        rule.onNodeWithContentDescription("More options").assertDoesNotExist()
        rule.onNodeWithTag("tool-HEAL").assertDoesNotExist()
        assertNotEquals("the image gets the room of the bars", fit, canvas.view)

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertFalse(canvas.fullScreen)
        rule.onNodeWithContentDescription("More options").assertExists()

        rule.onNodeWithContentDescription("Full screen").performClick()
        rule.onNodeWithContentDescription("Leave full screen").performClick()
        assertFalse(canvas.fullScreen)
    }

    @Test
    fun theGestureHintShowsOnce() {
        show(Tool.HEAL)
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.ui.value.message?.action == MessageAction.GESTURES
        }
        rule.onNodeWithText("Tap with two fingers to undo, three to redo").assertExists()
        rule.waitUntil(5_000) { runBlocking { store.load().gestureHintSeen } }

        val next = testModel(store = store)
        next.canvas.show(testImage())
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            next.ui.value.settings.gestureHintSeen
        }
        next.setCompact(true)
        assertEquals(null, next.ui.value.message)
    }

    private companion object {
        const val BLACK = 0xFF000000.toInt()
    }
}
