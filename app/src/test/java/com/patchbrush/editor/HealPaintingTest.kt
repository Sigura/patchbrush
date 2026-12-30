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
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import core.Point
import core.mask.maskBounds
import core.mask.strokeMask
import org.junit.Assert.assertArrayEquals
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

    private var inpainter = CountingInpainter()
    private var model = testModel(inpainter)
    private val canvas get() = model.canvas
    private var window by mutableStateOf(DpSize(400.dp, 800.dp))
    private var layout by mutableStateOf(EditorLayout.COMPACT)

    private fun show(tool: Tool = Tool.HEAL, image: EditorImage = testImage()) {
        canvas.show(image)
        model.selectTool(tool)
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(window).testTag("window")) {
                    EditorShell(ui, canvas, model, layout, EditorActions(
                        changeSettings = model::changeSettings, undo = model::undo, cancelFill = model::cancelFill,
                        applyMask = model::applyMask, clearMask = model::clearMask, repeatPatch = model::repeatPatch,
                        fillSelection = model::fillSelection, deselect = model::deselect, messageShown = model::messageShown,
                    ))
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
    private fun at(x: Double, y: Double) = canvas.view.toScreen(Point(x, y)).let { Offset(it.x.toFloat(), it.y.toFloat()) }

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

    private fun useRealFill() {
        inpainter = CountingInpainter(PatchMatchInpainter())
        model = testModel(inpainter)
    }

    /** The checkerboard of [testImage] with a red square at 180..219 x 140..179. */
    private fun markedImage() = testImage().also {
        it.bitmap.setPixels(IntArray(40 * 40) { RED }, 0, 40, 180, 140, 40, 40)
    }

    private fun isRed(argb: Int) = (argb shr 16 and 255) > (argb shr 8 and 255) + 40

    private fun setBrush(imagePixels: Float, autoApply: Boolean = true, strength: Float = 1f) =
        model.changeSettings(ToolSettings(sizeMode = SizeMode.IMAGE, sizeImage = imagePixels, autoApply = autoApply, healStrength = strength))

    @Test
    fun fillWithShowsOnlyWhereThereIsAModel() {
        layout = EditorLayout.EXPANDED
        window = DpSize(1280.dp, 1000.dp)
        show()
        rule.onNodeWithText("Fill with").assertDoesNotExist()
        rule.onNodeWithText("Search area").assertExists()
    }

    @Test
    fun anAiHealChangesOnlyTheHoleAndUndoBringsItBack() {
        // A stand-in for MI-GAN that makes everything white, which is the same in every channel order.
        var inputSize = 0
        val plane = core.inpaint.NEURAL_SIDE * core.inpaint.NEURAL_SIDE
        model = testModel(inpainter, neural = NeuralInpainter {
            FillModel { input -> inputSize = input.size; FloatArray(3 * plane) { 1f } }
        })
        layout = EditorLayout.EXPANDED
        window = DpSize(1280.dp, 1000.dp)
        val image = testImage()
        val before = image.pixels()
        show(image = image)
        setBrush(70f)
        rule.onNodeWithText("Fill with").assertExists()
        rule.onNodeWithText("AI").performClick()
        rule.waitForIdle()
        assertEquals(FillEngine.NEURAL, model.ui.value.settings.fillEngine)
        rule.onNodeWithText("Search area").assertDoesNotExist()

        node().performTouchInput { down(at(190.0, 160.0)); moveTo(at(210.0, 160.0)); up() }
        waitUntil { model.ui.value.canUndo && !model.ui.value.busy }
        assertEquals(4 * plane, inputSize)
        assertEquals("Smart Patch did not run", 0, inpainter.calls)
        val after = image.pixels()
        val painted = strokeMask(listOf(Point(190.0, 160.0), Point(210.0, 160.0)), 72.0, 400, 300)
        assertEquals("pixels changed outside the mask", 0, after.indices.count { painted[it].toInt() == 0 && after[it] != before[it] })
        assertEquals("the middle of the stroke", 0xFFFFFFFF.toInt(), after[160 * 400 + 200])

        rule.onNode(undoInMessage).performClick()
        waitUntil { !model.ui.value.dirty && !model.ui.value.busy }
        assertArrayEquals(before, image.pixels())
    }

    @Test
    fun aGentleHealTakesAFewTapsToReachAFullFill() {
        useRealFill()
        val image = markedImage()
        show(image = image)
        setBrush(70f, strength = ToolSettings().healStrength)
        val red = image.pixels().count(::isRed)
        val left = (1..5).map {
            val mark = image.document.historyMark()
            node().performTouchInput { down(at(190.0, 160.0)); moveTo(at(210.0, 160.0)); up() }
            waitUntil { image.document.historyMark() != mark && !model.ui.value.busy }
            image.pixels().count(::isRed)
        }
        assertEquals("one heal still leaves the red", red, left.first())
        assertEquals("five heals remove it", 0, left.last())
    }

    @Test
    fun healReplacesTheMarkedSquareAndUndoBringsItBack() {
        useRealFill()
        val image = markedImage()
        val before = image.pixels()
        show(image = image)
        setBrush(70f)
        node().performTouchInput { down(at(190.0, 160.0)); moveTo(at(210.0, 160.0)); up() }
        waitUntil { model.ui.value.canUndo && !model.ui.value.busy }

        val after = image.pixels()
        val painted = strokeMask(listOf(Point(190.0, 160.0), Point(210.0, 160.0)), 72.0, 400, 300)
        assertEquals("red pixels left", 0, after.count(::isRed))
        assertEquals("pixels changed outside the mask", 0, after.indices.count { painted[it].toInt() == 0 && after[it] != before[it] })
        assertTrue(canvas.mask.isEmpty())
        assertTrue(model.ui.value.dirty)

        rule.onNodeWithText("Area filled").assertExists()
        capture("heal-filled")
        rule.onNodeWithText("Undo").performClick()
        waitUntil { !model.ui.value.dirty && !model.ui.value.busy }
        assertArrayEquals(before, image.pixels())
        assertTrue(!model.ui.value.canUndo)
    }

    @Test
    fun holdingCompareShowsTheImageAsOpened() {
        useRealFill()
        show(image = markedImage())
        setBrush(70f)
        val spot = at(200.0, 160.0)
        fun shown(name: String) = capture(name).getPixel(spot.x.toInt(), spot.y.toInt())
        node().performTouchInput { down(at(190.0, 160.0)); moveTo(at(210.0, 160.0)); up() }
        waitUntil { model.ui.value.canUndo && !model.ui.value.busy }
        assertTrue(!isRed(shown("compare-edited")))

        val compare = rule.onNodeWithContentDescription("Hold to compare")
        compare.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(500)
        assertTrue("the original while held", isRed(shown("compare-held")))
        compare.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(500)
        assertTrue(!isRed(shown("compare-released")))
    }

    @Test
    fun withoutAutoApplyTwoStrokesAreFilledByOneApply() {
        useRealFill()
        val image = markedImage()
        image.bitmap.setPixels(IntArray(20 * 20) { RED }, 0, 20, 40, 40, 20, 20)
        val before = image.pixels()
        show(image = image)
        setBrush(70f, autoApply = false)
        rule.onNodeWithText("Apply").assertIsNotEnabled()
        node().performTouchInput { down(at(190.0, 160.0)); moveTo(at(210.0, 160.0)); up() }
        node().performTouchInput { down(at(50.0, 50.0)); up() }
        rule.waitForIdle()
        assertEquals(2, canvas.mask.size)
        assertEquals(0, inpainter.calls)
        val spot = at(50.0, 50.0)
        assertTrue(isMagenta(capture("heal-manual").getPixel(spot.x.toInt(), spot.y.toInt())))

        rule.onNodeWithText("Apply").performClick()
        waitUntil { model.ui.value.canUndo && !model.ui.value.busy }
        assertEquals("red pixels left", 0, image.pixels().count(::isRed))
        assertTrue(canvas.mask.isEmpty())

        rule.onNodeWithText("Undo").performClick()
        waitUntil { !model.ui.value.dirty && !model.ui.value.busy }
        assertArrayEquals("one undo takes both spots back", before, image.pixels())

        node().performTouchInput { down(at(50.0, 50.0)); up() }
        rule.onNodeWithText("Clear").performClick()
        assertTrue(canvas.mask.isEmpty())
    }

    @Test
    fun repeatFillsThePlaceOfTheLastHealAgainAsOneMoreUndoStep() {
        useRealFill()
        val image = markedImage()
        show(image = image)
        setBrush(70f)
        rule.onNodeWithContentDescription("Repeat").assertDoesNotExist()
        node().performTouchInput { down(at(190.0, 160.0)); moveTo(at(210.0, 160.0)); up() }
        waitUntil { model.ui.value.canUndo && !model.ui.value.busy }
        val hole = inpainter.hole
        val seed = inpainter.opts.seed
        val afterFirst = image.pixels()
        rule.onNodeWithText("Repeat").assertDoesNotExist()

        rule.onNodeWithContentDescription("Repeat").performClick()
        waitUntil { inpainter.calls == 2 && !model.ui.value.busy }
        assertArrayEquals("the same place", hole, inpainter.hole)
        assertTrue("another seed", inpainter.opts.seed != seed)

        rule.onNodeWithText("Undo").performClick()
        waitUntil { !model.ui.value.busy }
        assertArrayEquals("one undo takes only the repeat back", afterFirst, image.pixels())
        assertTrue(model.ui.value.dirty)
    }

    @Test
    fun hiddenMaskIsNotDrawn() {
        show()
        model.changeSettings(ToolSettings(showMask = false))
        node().performTouchInput { down(at(120.0, 150.0)); moveTo(at(280.0, 150.0)) }
        val middle = at(200.0, 150.0)
        assertTrue(!isMagenta(capture("heal-mask-hidden").getPixel(middle.x.toInt(), middle.y.toInt())))
        assertNotNull(canvas.stroke)
        node().performTouchInput { cancel() }
    }

    @Test
    fun cancelLeavesTheImageUnchangedAndTheOptionsReachTheFill() {
        val image = markedImage()
        val before = image.pixels()
        show(image = image)
        model.changeSettings(ToolSettings(sizeMode = SizeMode.IMAGE, sizeImage = 40f, patchRadius = 5, searchArea = SearchArea.WIDE))
        node().performTouchInput { down(at(200.0, 150.0)); up() }
        waitUntil { inpainter.calls == 1 }
        val scale = canvas.view.scale
        node().performMultiModalInput { key { keyDown(Key.CtrlLeft) }; mouse { moveTo(center); scroll(-3f) }; key { keyUp(Key.CtrlLeft) } }
        assertTrue("zoom works during a fill", canvas.view.scale > scale)
        rule.onNodeWithText("Cancel").performClick()
        waitUntil { !model.ui.value.busy }
        assertArrayEquals(before, image.pixels())
        assertTrue(!model.ui.value.canUndo)
        assertEquals(5, inpainter.opts.patchRadius)
        assertEquals("40 px hole and 60 px on each side", 160, inpainter.width)
    }

    @Test
    fun fillRebuildsTheSelectedRectangle() {
        useRealFill()
        val image = markedImage()
        val before = image.pixels()
        show(Tool.RECTANGLE, image)
        rule.onNodeWithText("Remove object").assertIsNotEnabled()
        rule.onNodeWithText("Select an area first").assertExists()

        node().performTouchInput { down(at(225.0, 185.0)); moveTo(at(200.0, 150.0)); moveTo(at(175.0, 135.0)); up() }
        waitUntil { model.ui.value.selectionPresent }
        rule.onNodeWithText("Select an area first").assertDoesNotExist()
        capture("selection")
        rule.onNodeWithText("Remove object").performClick()
        waitUntil { model.ui.value.canUndo && !model.ui.value.busy }
        val after = image.pixels()
        assertEquals("red pixels left", 0, after.count(::isRed))
        val outside = after.indices.filter { it % 400 !in 174..225 || it / 400 !in 134..185 }
        assertEquals("pixels changed outside the selection", 0, outside.count { after[it] != before[it] })

        rule.onNodeWithText("Deselect").performClick()
        assertNull(canvas.selection)
        rule.onNodeWithText("Remove object").assertIsNotEnabled()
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
        val diameter = model.ui.value.settings.sizeScreen / oldView.scale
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
    fun wheelZoomsAtThePointerAltWheelAndTrackpadScrollAndMiddleButtonPans() {
        show(Tool.PAN)
        val start = canvas.view
        val pointer = Offset(150f, 250f)
        val anchor = canvas.toImage(pointer.x, pointer.y)
        node().performMultiModalInput { mouse { moveTo(pointer); repeat(3) { advanceEventTime(100); scroll(-1f) } } }
        assertEquals(start.scale * 1.15 * 1.15 * 1.15, canvas.view.scale, 1e-3)
        val after = canvas.toImage(pointer.x, pointer.y)
        assertEquals(anchor.x, after.x, 0.01)
        assertEquals(anchor.y, after.y, 0.01)

        val wheeled = canvas.view
        node().performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { advanceEventTime(100); scroll(1f) }
            key { keyUp(Key.CtrlLeft) }
        }
        assertEquals(wheeled.scale / 1.15, canvas.view.scale, 1e-3)

        val zoomedOut = canvas.view
        node().performMultiModalInput {
            key { keyDown(Key.AltLeft) }
            mouse { scroll(1f) }
            key { keyUp(Key.AltLeft) }
        }
        assertEquals(zoomedOut.scale, canvas.view.scale, 0.0)
        assertTrue("Alt + wheel down moves the image up", canvas.view.ty < zoomedOut.ty)

        val scrolled = canvas.view
        node().performMultiModalInput { mouse { scroll(0.4f) } }
        assertEquals("a trackpad swipe does not zoom", scrolled.scale, canvas.view.scale, 0.0)
        assertTrue("a trackpad swipe down moves the image up", canvas.view.ty < scrolled.ty)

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

    private companion object {
        const val RED = 0xFFFF0000.toInt()
    }
}
