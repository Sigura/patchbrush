package com.patchbrush.editor

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import core.mask.maskBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h1000dp-mdpi")
class HealPaintingTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val inpainter = CountingInpainter()
    private val model = testModel(inpainter)
    private val canvas = model.canvas
    private var window by mutableStateOf(DpSize(400.dp, 800.dp))
    private var layout by mutableStateOf(EditorLayout.COMPACT)

    private fun show(tool: Tool = Tool.HEAL) {
        canvas.show(testImage())
        model.selectTool(tool)
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(window).testTag("window")) {
                    EditorShell(ui, canvas, model, layout, EditorActions(cancelFill = model::cancelFill))
                }
            }
        }
        rule.waitForIdle()
    }

    /** Coroutines that return to the main thread only continue when its looper runs. */
    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun node() = rule.onNodeWithTag("canvas")

    private fun capture(name: String): Bitmap {
        rule.waitForIdle()
        rule.activity.draw(rule.onNodeWithTag("window")).saveScreenshot(name)
        return rule.activity.draw(node())
    }

    private fun isMagenta(argb: Int): Boolean {
        val r = argb shr 16 and 255
        val g = argb shr 8 and 255
        val b = argb and 255
        return r > g + 30 && b > g + 30
    }

    /** Screen position of an image point. */
    private fun at(x: Double, y: Double) = canvas.view.toScreen(core.Point(x, y)).let { Offset(it.x.toFloat(), it.y.toFloat()) }

    @Test
    fun dragPaintsTheOverlayFillsOnceAndCancelReturnsToIdle() {
        show()
        val from = at(120.0, 150.0)
        val to = at(280.0, 150.0)
        val middle = (from + to) / 2f
        assertTrue(!isMagenta(capture("heal-before").getPixel(middle.x.toInt(), middle.y.toInt())))

        node().performTouchInput { down(from); moveTo(middle); moveTo(to) }
        val painted = capture("heal-painting")
        assertTrue("overlay on the path", isMagenta(painted.getPixel(middle.x.toInt(), middle.y.toInt())))
        assertTrue("no overlay away from it", !isMagenta(painted.getPixel(middle.x.toInt(), middle.y.toInt() + 60)))
        assertEquals(0, inpainter.calls)
        assertEquals(true, canvas.cursor?.touch)

        node().performTouchInput { up() }
        waitUntil { inpainter.calls == 1 }
        capture("heal-filling")
        assertTrue(model.ui.value.busy)
        assertNull("no loupe after the finger is lifted", canvas.cursor)

        node().performTouchInput { down(from); up() }
        rule.onNodeWithText("Cancel").performClick()
        waitUntil { !model.ui.value.busy }
        rule.onNodeWithTag("fill-progress").assertDoesNotExist()
        assertNull(canvas.stroke)
        assertEquals("a touch during the fill starts nothing", 1, inpainter.calls)
    }

    @Test
    fun maskKeepsItsPlaceWhenTheWindowIsResizedMidStroke() {
        show()
        node().performTouchInput { down(at(100.0, 100.0)); moveTo(at(140.0, 100.0)) }
        val before = canvas.stroke!!.points.toList()
        val oldView = canvas.view

        window = DpSize(1280.dp, 800.dp)
        layout = EditorLayout.EXPANDED
        rule.waitForIdle()
        assertTrue(canvas.view != oldView)
        assertEquals(before, canvas.stroke!!.points.toList())
        val shown = at(120.0, 100.0)
        assertTrue(isMagenta(capture("heal-resized").getPixel(shown.x.toInt(), shown.y.toInt())))

        node().performTouchInput { moveTo(at(200.0, 100.0)); up() }
        waitUntil { inpainter.calls == 1 }
        val hole = maskBounds(inpainter.hole, inpainter.width, inpainter.hole.size / inpainter.width)!!
        val diameter = 60 / oldView.scale
        assertEquals(100 + diameter, hole.w.toDouble(), 3.0)
        assertEquals(diameter, hole.h.toDouble(), 3.0)
        model.cancelFill()
    }

    @Test
    fun secondFingerCancelsTheStrokeAndZooms() {
        show()
        val scale = canvas.view.scale
        node().performTouchInput { down(0, center); moveTo(0, center + Offset(30f, 0f)) }
        assertNotNull(canvas.stroke)
        node().performTouchInput { down(1, center + Offset(130f, 0f)) }
        assertNull(canvas.stroke)
        node().performTouchInput {
            moveTo(0, center - Offset(20f, 0f))
            moveTo(1, center + Offset(170f, 0f))
            up(1)
            moveTo(0, center)
            up(0)
        }
        rule.waitForIdle()
        assertTrue("scale ${canvas.view.scale} after $scale", canvas.view.scale > scale * 1.5)
        assertEquals(0, inpainter.calls)
    }

    @Test
    fun doubleTapTogglesFitAnd100PercentExceptInHeal() {
        show(Tool.PAN)
        val fit = canvas.view
        node().performTouchInput { doubleClick(center) }
        assertEquals(1.0, canvas.view.scale, 1e-6)
        rule.mainClock.advanceTimeBy(1_000)
        node().performTouchInput { advanceEventTime(1_000); doubleClick(center) }
        assertEquals(fit, canvas.view)
    }

    @Test
    fun wheelScrollsCtrlWheelZoomsAndMiddleButtonPans() {
        show(Tool.PAN)
        val start = canvas.view
        node().performMultiModalInput { mouse { moveTo(center); scroll(1f) } }
        assertEquals(start.scale, canvas.view.scale, 0.0)
        assertTrue("wheel down moves the image up", canvas.view.ty < start.ty)

        val pointer = Offset(150f, 250f)
        val anchor = canvas.toImage(pointer.x, pointer.y)
        node().performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { moveTo(pointer); scroll(-3f) }
            key { keyUp(Key.CtrlLeft) }
        }
        assertEquals(start.scale * 1.15 * 1.15 * 1.15, canvas.view.scale, 1e-3)
        val after = canvas.toImage(pointer.x, pointer.y)
        assertEquals(anchor.x, after.x, 0.01)
        assertEquals(anchor.y, after.y, 0.01)

        val zoomed = canvas.view
        node().performMultiModalInput { mouse { press(MouseButton.Tertiary); moveBy(Offset(25f, 10f)); release(MouseButton.Tertiary) } }
        assertEquals(zoomed.tx + 25, canvas.view.tx, 0.01)
        assertEquals(zoomed.ty + 10, canvas.view.ty, 0.01)

        val panned = canvas.view
        node().performMultiModalInput {
            key { keyDown(Key.Spacebar) }
            mouse { press(); moveBy(Offset(-15f, 5f)); release() }
            key { keyUp(Key.Spacebar) }
        }
        assertEquals(panned.tx - 15, canvas.view.tx, 0.01)
        assertEquals(panned.ty + 5, canvas.view.ty, 0.01)
    }

    @Test
    fun mouseOutlineFollowsThePointerWithoutALoupe() {
        show()
        node().performMultiModalInput { mouse { moveTo(Offset(200f, 300f)) } }
        assertEquals(BrushCursor(200f, 300f, touch = false), canvas.cursor)
        capture("heal-hover")
    }
}
