package com.patchbrush.editor

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.patchbrush.R
import core.LRect
import core.Point
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.hypot

/** [testImage] is 400 x 300 with squares of 20 px in two colours. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h1000dp-mdpi")
class PaintToolsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val model = testModel()
    private val canvas get() = model.canvas
    private val image = testImage()
    private val start = image.pixels()
    private val settings get() = model.ui.value.settings

    private fun show(tool: Tool, change: ToolSettings.() -> ToolSettings = { this }) {
        canvas.show(image)
        model.selectTool(tool)
        model.changeSettings(ToolSettings(sizeMode = SizeMode.IMAGE, sizeImage = 20f, hardness = 1f, color = RED).change())
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(400.dp, 800.dp)) {
                    EditorShell(ui, canvas, model, EditorLayout.COMPACT, EditorActions(
                        changeSettings = model::changeSettings, undo = model::undo, setCloneSource = model::setCloneSource, resetCloneSource = model::resetCloneSource,
                        messageShown = model::messageShown,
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

    private fun drag(x0: Int, y0: Int, x1: Int, y1: Int) = node().performTouchInput {
        advanceEventTime(1_000)
        down(at(x0, y0))
        moveTo(at((x0 + x1) / 2, (y0 + y1) / 2))
        moveTo(at(x1, y1))
        up()
    }

    private fun tap(x: Int, y: Int) = node().performTouchInput { advanceEventTime(1_000); click(at(x, y)) }

    /** Waits until the stroke that began after `mark` is a step. */
    private fun awaitStep(mark: Int) = waitUntil { image.document.historyMark() != mark && !model.ui.value.busy }

    private fun stroke(x0: Int, y0: Int, x1: Int, y1: Int) {
        val mark = image.document.historyMark()
        drag(x0, y0, x1, y1)
        awaitStep(mark)
    }

    private fun pixel(x: Int, y: Int) = image.bitmap.getPixel(x, y)

    @Test
    fun aStraightStrokeChangesOnlyPixelsWithinTheBrushRadiusAndIsOneStep() {
        show(Tool.BRUSH)
        stroke(100, 150, 300, 150)
        val after = image.pixels()
        for (i in after.indices) {
            val x = i % 400 + 0.5
            val distance = hypot(x - x.coerceIn(100.0, 300.0), i / 400 + 0.5 - 150)
            // Half a pixel for the smooth edge, and half for where the touch lands on the screen.
            if (distance > 11) assertEquals("pixel $i", start[i], after[i])
            // Dabs are 15% of 20 px apart, so the last one can lie 3 px before the end.
            if (distance < 8.5 && x < 297) assertEquals("pixel $i", RED, after[i])
        }
        assertTrue(model.ui.value.dirty)
        model.undo()
        waitUntil { !model.ui.value.busy }
        assertArrayEquals(start, image.pixels())
        assertFalse(model.ui.value.canUndo)
    }

    private fun shiftMouse(points: List<Offset>) = node().performMultiModalInput {
        key { keyDown(Key.ShiftLeft) }
        mouse { moveTo(points[0]); press(); points.drop(1).forEach { moveTo(it) }; release() }
        key { keyUp(Key.ShiftLeft) }
    }

    @Test
    fun shiftClickDrawsAStraightLineFromTheEndOfTheLastStroke() {
        show(Tool.BRUSH)
        stroke(100, 150, 100, 152)
        assertEquals(start[150 * 400 + 200], pixel(200, 150))
        val mark = image.document.historyMark()
        shiftMouse(listOf(at(300, 150)))
        awaitStep(mark)
        for (x in listOf(150, 200, 250, 295)) assertEquals("x $x", RED, pixel(x, 150))
        assertEquals("rows away from the line keep their pixels", start[100 * 400 + 200], pixel(200, 100))
        model.undo()
        waitUntil { !model.ui.value.busy }
        assertEquals("the line is one step", start[150 * 400 + 200], pixel(200, 150))
    }

    @Test
    fun theLineToolPaintsStraightFromWhereTheDragStartsToWhereItEnds() {
        show(Tool.LINE)
        val mark = image.document.historyMark()
        node().performTouchInput {
            advanceEventTime(1_000)
            down(at(100, 150))
            moveTo(at(200, 50))
        }
        val (from, to) = canvas.line!!
        for ((value, expected) in listOf(from.x to 100.0, from.y to 150.0, to.x to 200.0, to.y to 50.0)) assertEquals(expected, value, 1.0)
        node().performTouchInput { moveTo(at(300, 150)); up() }
        awaitStep(mark)
        assertEquals(null, canvas.line)
        for (x in listOf(105, 150, 200, 250, 295)) assertEquals("x $x", RED, pixel(x, 150))
        assertEquals("the path of the finger is not painted", start[60 * 400 + 200], pixel(200, 60))
        model.undo()
        waitUntil { !model.ui.value.busy }
        assertArrayEquals("the line is one step", start, image.pixels())
    }

    @Test
    fun shiftDragSetsTheBrushSizeAndPaintsNothing() {
        show(Tool.BRUSH)
        val from = at(200, 150)
        shiftMouse(listOf(from, from + Offset(30f, 0f), from + Offset(60f, 0f)))
        rule.waitForIdle()
        val larger = model.ui.value.settings.size
        assertTrue("size $larger", larger > 20f)
        shiftMouse(listOf(from, from - Offset(30f, 0f), from - Offset(60f, 0f)))
        rule.waitForIdle()
        assertTrue("size ${model.ui.value.settings.size}", model.ui.value.settings.size < larger)
        assertArrayEquals(start, image.pixels())
        assertFalse(model.ui.value.dirty)
    }

    @Test
    fun quickStrokesAreAllPaintedAndUndoneOneByOne() {
        show(Tool.BRUSH)
        rule.runOnUiThread {
            for (y in listOf(50, 150, 250)) {
                val p = at(200, y)
                model.down(p.x, p.y)
                model.up(p.x, p.y)
            }
            model.undo()
        }
        waitUntil { !model.ui.value.busy }
        assertEquals(listOf(RED, RED, start[250 * 400 + 200]), listOf(50, 150, 250).map { pixel(200, it) })
    }

    @Test
    fun aSecondFingerTakesTheStrokeBack() {
        show(Tool.BRUSH)
        node().performTouchInput { down(0, at(100, 150)); moveTo(0, at(200, 150)) }
        waitUntil { pixel(150, 150) == RED }
        node().performTouchInput { down(1, at(300, 200)); moveTo(1, at(340, 240)); up(1); up(0) }
        waitUntil { pixel(150, 150) != RED }
        assertArrayEquals(start, image.pixels())
        assertFalse(model.ui.value.canUndo)
    }

    @Test
    fun theEraserBringsBackTheOpenedPhotoOnTheBackground() {
        image.bitmap.setHasAlpha(false)
        show(Tool.BRUSH)
        stroke(100, 150, 200, 150)
        assertEquals(RED, pixel(150, 150))
        model.selectTool(Tool.ERASER)
        stroke(100, 150, 200, 150)
        assertEquals(start[150 * 400 + 150], pixel(150, 150))
        assertEquals(start[0], pixel(0, 0))
    }

    @Test
    fun strokesStayInsideTheSelection() {
        show(Tool.BRUSH)
        val mask = RectangleShape(LRect(150.0, 100.0, 50.0, 100.0)).mask(image)
        rule.runOnUiThread { canvas.selection = image.selection(mask) }
        stroke(100, 150, 300, 150)
        val after = image.pixels()
        assertEquals(RED, pixel(170, 150))
        assertEquals(0, after.indices.count { mask[it].toInt() == 0 && after[it] != start[it] })
    }

    @Test
    fun choosingCloneSetsTheSourceWithTheFirstTapAndTheDistanceStays() {
        for (x in 0 until 40) for (y in 0 until 40) image.bitmap.setPixel(x, y, 0xFF000000.toInt() or (x * 6 shl 8) or y * 6)
        show(Tool.CLONE)
        assertTrue(model.ui.value.settingCloneSource)
        rule.onNodeWithText("Set source").performClick()
        tap(200, 200)
        assertEquals(R.string.clone_needs_source, model.ui.value.message?.text)
        model.selectTool(Tool.HEAL)
        model.selectTool(Tool.CLONE)
        tap(20, 20)
        assertNotNull(canvas.cloneSource)
        assertFalse(model.ui.value.settingCloneSource)
        assertFalse("setting the source paints nothing", model.ui.value.canUndo)

        stroke(200, 200, 205, 200)
        val green = { argb: Int -> argb shr 8 and 255 }
        val blue = { argb: Int -> argb and 255 }
        assertTrue("${pixel(200, 200).toUInt().toString(16)}", abs(green(pixel(200, 200)) - 120) <= 12 && abs(blue(pixel(200, 200)) - 120) <= 12)
        stroke(210, 210, 212, 210)
        assertTrue("the same distance", abs(green(pixel(210, 210)) - 180) <= 12 && abs(blue(pixel(210, 210)) - 180) <= 12)
    }

    @Test
    fun aPinchDoesNotFixTheCloneDistance() {
        show(Tool.CLONE)
        tap(30, 30)
        val source = canvas.cloneSource
        // Further than the touch slop: a shorter pinch is a two-finger tap, which undoes.
        node().performTouchInput { down(0, at(100, 150)); moveTo(0, at(140, 150)); down(1, at(300, 200)); moveTo(1, at(305, 205)); up(1); up(0) }
        rule.waitForIdle()
        assertEquals(source, canvas.cloneSource)
        image.bitmap.setPixels(IntArray(400) { RED }, 0, 20, 20, 20, 20, 20)
        stroke(210, 210, 212, 210)
        assertEquals("copies from the source", RED, pixel(210, 210))
    }

    @Test
    fun backToSourceCopiesFromTheSetPointAgain() {
        for (x in 0 until 40) for (y in 0 until 40) image.bitmap.setPixel(x, y, 0xFF000000.toInt() or (x * 6 shl 8) or y * 6)
        show(Tool.CLONE)
        tap(20, 20)
        stroke(200, 200, 205, 200)
        assertEquals(25.0, canvas.cloneSource!!.x, 1.0)
        rule.onNodeWithText("Back to source").performClick()
        assertEquals(20.0, canvas.cloneSource!!.x, 1.0)
        assertEquals(20.0, canvas.cloneSource!!.y, 1.0)
        stroke(300, 100, 302, 100)
        val green = { argb: Int -> argb shr 8 and 255 }
        val blue = { argb: Int -> argb and 255 }
        assertTrue("${pixel(300, 100).toUInt().toString(16)}", abs(green(pixel(300, 100)) - 120) <= 12 && abs(blue(pixel(300, 100)) - 120) <= 12)
    }

    @Test
    fun theStraightLineCloneCopiesAlongTheLineOnRelease() {
        image.bitmap.setPixels(IntArray(400 * 40) { RED }, 0, 400, 0, 0, 400, 40)
        show(Tool.CLONE)
        tap(100, 20)
        rule.onNodeWithText("Straight line").performClick()
        assertTrue(settings.cloneLine)
        val mark = image.document.historyMark()
        node().performTouchInput {
            advanceEventTime(1_000)
            down(at(100, 150))
            moveTo(at(200, 250))
        }
        assertNotNull(canvas.line)
        assertFalse("nothing is painted before release", model.ui.value.canUndo)
        node().performTouchInput { moveTo(at(300, 150)); up() }
        awaitStep(mark)
        for (x in listOf(110, 200, 290)) assertEquals("x $x", RED, pixel(x, 150))
        assertEquals("the path of the finger is not painted", start[250 * 400 + 200], pixel(200, 250))
    }

    @Test
    fun altClickSetsTheCloneSource() {
        show(Tool.CLONE)
        node().performMultiModalInput {
            key { keyDown(Key.AltLeft) }
            mouse { moveTo(at(50, 60)); press(); release() }
            key { keyUp(Key.AltLeft) }
        }
        assertEquals(50.0, canvas.cloneSource!!.x, 1.0)
        assertEquals(60.0, canvas.cloneSource!!.y, 1.0)
    }

    @Test
    fun wetPaintWithoutColourSmudgesWhatIsThere() {
        show(Tool.WET) { copy(wetness = 1f, mix = 0f) }
        stroke(110, 110, 170, 110)
        val changed = image.pixels().withIndex().filter { (i, v) -> v != start[i] }
        assertTrue(changed.isNotEmpty())
        assertTrue("no red from the brush", changed.none { (_, v) -> (v shr 16 and 255) > (v shr 8 and 255) })
    }

    @Test
    fun theEyedropperAveragesItsSampleAndRemembersColours() {
        show(Tool.EYEDROPPER)
        image.bitmap.setPixel(50, 50, 0xFF00FF00.toInt())
        tap(50, 50)
        waitUntil { settings.recentColors.isNotEmpty() }
        val single = settings.color
        model.changeSettings(settings.copy(sampleSize = 5))
        tap(50, 50)
        waitUntil { settings.recentColors.size == 2 }
        assertTrue("25 pixels are closer to the square than one", settings.color != single || single == start[50 * 400 + 50])
        assertEquals(settings.color, settings.recentColors.first())
        assertArrayEquals("picking changes nothing", intArrayOf(start[0], start[399]), intArrayOf(pixel(0, 0), pixel(399, 0)))

        val many = (1..12).fold(settings) { s, i -> s.withColor(i) }
        assertEquals((12 downTo 5).toList(), many.recentColors)
    }

    @Test
    fun theColourUnderTheFingerIsShownWhilePicking() {
        show(Tool.EYEDROPPER) { copy(sampleSize = 1) }
        image.bitmap.setPixel(50, 50, 0xFF00FF00.toInt())
        node().performTouchInput { advanceEventTime(1_000); down(at(150, 150)); moveTo(at(50, 50)) }
        waitUntil { canvas.sampled == 0xFF00FF00.toInt() }
        assertEquals("nothing is picked before the finger is lifted", RED, settings.color)
        node().performTouchInput { up() }
        waitUntil { settings.color == 0xFF00FF00.toInt() }
        assertEquals(null, canvas.sampled)
    }

    @Test
    fun aColourPickedFromADisplayP3PhotoPaintsTheSamePixels() {
        val bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888, true, ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
        val surface = ImageSurface(BitmapSurface(bitmap))
        val stored = byteArrayOf(120, 90, 60, -1)
        surface.write(core.IntRect(0, 0, 10, 10), ByteArray(400) { stored[it % 4] })
        val picked = EditorImage(bitmap, 10, 10).colorAt(Point(5.0, 5.0), 3)!!
        for ((i, level) in surface.components(picked).withIndex()) assertEquals(stored[i].toDouble(), level.toDouble(), 1.0)
    }

    @Test
    fun aLongPressPicksTheColourInsteadOfPainting() {
        show(Tool.BRUSH)
        node().performTouchInput { down(at(50, 50)); advanceEventTime(800) }
        rule.mainClock.advanceTimeBy(800)
        waitUntil { settings.color != RED }
        node().performTouchInput { moveTo(at(150, 50)); up() }
        rule.waitForIdle()
        assertEquals(start[50 * 400 + 50], settings.color)
        assertArrayEquals(start, image.pixels())
        assertFalse(model.ui.value.canUndo)
    }

    @Test
    fun twoFingersUndoAndThreeRedo() {
        show(Tool.BRUSH)
        stroke(100, 150, 200, 150)
        val painted = image.pixels()
        fun tapWith(fingers: Int) = node().performTouchInput {
            advanceEventTime(1_000)
            for (i in 0 until fingers) down(i, at(60 + 80 * i, 220))
            advanceEventTime(50)
            for (i in 0 until fingers) up(i)
        }
        tapWith(2)
        waitUntil { model.ui.value.canRedo && !model.ui.value.busy }
        assertArrayEquals(start, image.pixels())
        tapWith(3)
        waitUntil { model.ui.value.canUndo && !model.ui.value.busy }
        assertArrayEquals(painted, image.pixels())
    }

    @Test
    fun theColourDialogSetsTheColour() {
        show(Tool.BRUSH)
        rule.onNodeWithContentDescription("Show tool options").performClick()
        rule.onNodeWithText("Other color").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Brightness").performTouchInput { click(Offset(12f, centerY)) }
        rule.waitForIdle()
        rule.onNodeWithText("Use color").performClick()
        assertEquals(0xFF000000.toInt(), settings.color)
        assertEquals(listOf(0xFF000000.toInt()), settings.recentColors)
    }

    @Test
    fun aSaveWaitsForTheStrokeThatIsStillDrawing() {
        show(Tool.BRUSH)
        rule.runOnUiThread {
            val p = at(200, 150)
            model.down(p.x, p.y)
            model.up(p.x, p.y)
            model.save(Uri.parse("content://test/copy"))
        }
        waitUntil { !model.ui.value.saving }
        assertEquals(RED, pixel(200, 150))
        assertFalse("the stroke is in the file", model.ui.value.dirty)
    }

    private companion object {
        const val RED = 0xFFFF0000.toInt()
    }
}
