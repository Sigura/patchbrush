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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import core.IntRect
import core.LRect
import core.Point
import core.document.PixelChange
import core.document.Turn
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
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h1000dp-mdpi")
class CropAndLayersTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val image = testImage()
    private val document get() = image.document
    private val pasted = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(RED) }
    private val model = testModel(PatchMatchInpainter(), load = { EditorImage(pasted, pasted.width, pasted.height, ImageSource(it, "Pasted", "image/png", false)) })
    private val canvas get() = model.canvas

    private fun show(tool: Tool, layout: EditorLayout = EditorLayout.EXPANDED) {
        canvas.show(image)
        model.selectTool(tool)
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(if (layout == EditorLayout.COMPACT) 400.dp else 1200.dp, 900.dp).testTag("window")) {
                    EditorShell(ui, canvas, model, layout, EditorActions(
                        selectTool = model::selectTool, changeSettings = model::changeSettings, undo = model::undo,
                        fillSelection = model::fillSelection, applyCrop = model::applyCrop, cancelCrop = model::resetCrop, turn = model::turn,
                        setActiveLayer = model::setActiveLayer, setLayerVisible = model::setLayerVisible, moveLayer = model::moveLayer,
                        mergeLayerDown = model::mergeLayerDown, removeLayer = model::removeLayer,
                        pasteLayer = { model.pasteLayer(Uri.parse("content://test/pasted")) },
                    ))
                }
            }
        }
        rule.waitForIdle()
    }

    private fun settle() {
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            !model.ui.value.busy
        }
        rule.waitForIdle()
    }

    private fun pressLayer(label: String) {
        rule.onNodeWithContentDescription(label).performScrollTo().performClick()
        settle()
    }

    private fun press(text: String) {
        rule.onNodeWithText(text).performScrollTo().performClick()
        settle()
    }

    private fun at(x: Int, y: Int) = canvas.view.toScreen(Point(x.toDouble(), y.toDouble())).let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun drag(x0: Int, y0: Int, x1: Int, y1: Int) {
        rule.onNodeWithTag("canvas").performTouchInput { advanceEventTime(1_000); down(at(x0, y0)); moveTo(at((x0 + x1) / 2, (y0 + y1) / 2)); moveTo(at(x1, y1)); up() }
        settle()
    }

    private fun shown() = document.flatten().toBitmap().let { b -> IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) } }

    private fun undo() {
        model.undo()
        settle()
    }

    private fun names() = document.layers.map { it.name }

    @Test
    fun cropCutsTheFrameAndUndoBringsTheImageBack() {
        show(Tool.CROP)
        val before = shown()
        rule.onNodeWithText("Apply").assertIsNotEnabled()
        drag(0, 0, 100, 60)
        assertEquals(400, document.width)
        rule.onNodeWithText("300 x 240").assertExists()
        press("Apply")
        assertEquals(300 to 240, document.width to document.height)
        assertEquals(300 to 240, image.width to image.height)
        val cropped = shown()
        for (i in cropped.indices) assertEquals("pixel $i", before[(i / 300 + 60) * 400 + i % 300 + 100], cropped[i])
        assertEquals("a new frame around the whole result", LRect(0.0, 0.0, 300.0, 240.0), canvas.crop)
        undo()
        assertEquals(400 to 300, image.width to image.height)
        assertArrayEquals(before, shown())
    }

    @Test
    fun cancelResetsTheFrameAndRatioAndSnapDecideTheSize() {
        show(Tool.CROP)
        drag(395, 295, 195, 195)
        assertEquals(200.0, canvas.crop!!.w, 1.0)
        press("Cancel")
        assertEquals(LRect(0.0, 0.0, 400.0, 300.0), canvas.crop)
        assertFalse(model.ui.value.canUndo)

        press("1:1")
        rule.onNodeWithText("300 x 300").assertExists()
        press("Round to 64 px")
        rule.onNodeWithText("256 x 256").assertExists()
        press("Apply")
        assertEquals(256 to 256, document.width to document.height)
    }

    @Test
    fun theFrameMovesWhenItIsDraggedInside() {
        show(Tool.CROP)
        press("1:1")
        drag(200, 150, 120, 150)
        assertEquals(0.0, canvas.crop!!.x, 1e-9)
        assertEquals(300.0, canvas.crop!!.w, 1e-9)
    }

    @Test
    fun rotatingAndFlippingAreStepsAndDropTheSelection() {
        // The squares alone look the same when flipped vertically.
        image.bitmap.setPixel(0, 0, RED)
        show(Tool.CROP)
        val before = shown()
        canvas.selection = image.selection(ByteArray(400 * 300) { 1 })
        rule.onNodeWithContentDescription("Rotate right").performClick()
        settle()
        assertNull(canvas.selection)
        assertEquals(300 to 400, image.width to image.height)
        assertEquals("the lower left corner is now at the top left", before[299 * 400], shown()[0])
        rule.onNodeWithContentDescription("Rotate left").performClick()
        settle()
        assertArrayEquals(before, shown())
        for (name in listOf("Flip horizontally", "Flip vertically")) {
            rule.onNodeWithContentDescription(name).performClick()
            settle()
            assertFalse(before.contentEquals(shown()))
            undo()
            assertArrayEquals(before, shown())
        }
    }

    @Test
    fun aFlipAndItsUndoDropHealMarksThatWaitForApply() {
        show(Tool.HEAL)
        model.changeSettings(ToolSettings(autoApply = false))
        drag(100, 100, 120, 100)
        assertEquals(1, canvas.mask.size)
        model.turn(Turn.FLIP_HORIZONTAL)
        settle()
        assertTrue(canvas.mask.isEmpty())
        drag(100, 100, 120, 100)
        undo()
        assertTrue(canvas.mask.isEmpty())
    }

    @Test
    fun undoingACropDuringASelectionLeavesNoSelectionOfTheOldSize() {
        show(Tool.WAND)
        rule.runOnUiThread { canvas.crop = LRect(0.0, 0.0, 200.0, 100.0); model.applyCrop() }
        settle()
        assertEquals(200, document.width)
        rule.runOnUiThread {
            val p = at(50, 50)
            model.down(p.x, p.y)
            model.up(p.x, p.y)
            model.undo()
        }
        settle()
        assertEquals(400, document.width)
        assertNull(canvas.selection)
        assertFalse(model.ui.value.selectionPresent)
    }

    @Test
    fun aCroppedOrRotatedPhotoStaysOpaqueSoHeicIsSavedAsJpeg() {
        val photo = testImage().bitmap.apply { setHasAlpha(false) }
        val heic = EditorImage(photo, 400, 300, ImageSource(Uri.parse("content://test/1"), "a.heic", "image/heic", false))
        heic.document.turn(Turn.RIGHT)
        heic.document.crop(IntRect(10, 10, 100, 100))
        assertEquals(ImageFormat.JPEG, heic.format)
        heic.document.edit(listOf(PixelChange(IntRect(0, 0, 1, 1), ByteArray(4))))
        assertEquals("an erased pixel needs transparency", ImageFormat.PNG, heic.format)
    }

    @Test
    fun everyLayerActionWorksByTouch() {
        show(Tool.PAN)
        val background = shown()
        rule.onNodeWithContentDescription("Merge down").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Delete").assertIsNotEnabled()

        pressLayer("Paste image")
        assertEquals(listOf("", "Pasted"), names())
        assertEquals("in the middle", LRect(150.0, 125.0, 100.0, 50.0), document.active.place)
        assertEquals(RED, shown()[150 * 400 + 200])
        rule.onNodeWithTag("layer-1").assertIsSelected()

        rule.onNodeWithContentDescription("Hide Pasted").performScrollTo().performClick()
        settle()
        assertArrayEquals(background, shown())
        rule.onNodeWithContentDescription("Show Pasted").performScrollTo().performClick()
        settle()

        pressLayer("Move down")
        assertEquals(listOf("Pasted", ""), names())
        assertArrayEquals("behind the background", background, shown())
        pressLayer("Move up")
        assertEquals(listOf("", "Pasted"), names())

        rule.onNodeWithTag("layer-0").performScrollTo().performClick()
        settle()
        assertEquals(0, document.activeIndex)
        rule.onNodeWithTag("layer-1").performScrollTo().performClick()
        settle()

        val layered = shown()
        pressLayer("Merge down")
        assertEquals(listOf(""), names())
        assertArrayEquals(layered, shown())
        undo()
        assertEquals(listOf("", "Pasted"), names())

        pressLayer("Delete")
        assertEquals(listOf(""), names())
        assertArrayEquals(background, shown())
        undo()
        assertArrayEquals(layered, shown())
    }

    @Test
    fun inACompactWindowTheLayersOpenInASheet() {
        show(Tool.PAN, EditorLayout.COMPACT)
        rule.onNodeWithTag("layer-0").assertDoesNotExist()
        rule.onNodeWithContentDescription("Layers").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("layer-0").assertIsSelected()
        rule.onNodeWithContentDescription("Paste image").assertIsEnabled()
    }

    @Test
    fun aPastedImageIsFittedAndConvertedToTheColoursOfTheDocument() {
        val p3 = Bitmap.createBitmap(1000, 600, Bitmap.Config.ARGB_8888, true, ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
        p3.eraseColor(0xFF336699.toInt())
        val model = testModel(load = { EditorImage(p3, 1000, 600, ImageSource(it, "Pasted", "image/png", false)) })
        model.canvas.show(image)
        model.pasteLayer(Uri.parse("content://test/pasted"))
        rule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); !model.ui.value.busy }
        assertEquals(LRect(0.0, 30.0, 400.0, 240.0), document.active.place)
        assertEquals(document.layers[0].surface.colorSpace, document.active.surface.colorSpace)
        val color = shown()[150 * 400 + 200]
        for (shift in listOf(0, 8, 16)) assertEquals((0xFF336699.toInt() shr shift and 255).toDouble(), (color shr shift and 255).toDouble(), 2.0)
    }

    @Test
    fun moveDragsTheLayerAndItsCornerScalesIt() {
        show(Tool.MOVE)
        pressLayer("Paste image")
        drag(200, 150, 230, 110)
        assertEquals(LRect(180.0, 85.0, 100.0, 50.0), document.active.place)
        assertNull(canvas.movedTo)
        drag(280, 135, 330, 160)
        val scaled = document.active.place
        assertEquals(LRect(180.0, 85.0, scaled.w, scaled.h), scaled)
        assertEquals(150.0, scaled.w, 2.0)
        assertEquals("keeps the ratio", 2.0, scaled.w / scaled.h, 1e-9)
        assertEquals("no pixels are lost yet", 100, document.active.surface.width)
        undo()
        undo()
        assertEquals(LRect(150.0, 125.0, 100.0, 50.0), document.active.place)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun shiftLetsTheCornerScaleTheLayerFreely() {
        show(Tool.MOVE)
        pressLayer("Paste image")
        drag(200, 150, 230, 110)
        rule.onNodeWithTag("canvas").performMultiModalInput {
            key { keyDown(Key.ShiftLeft) }
            mouse { moveTo(at(280, 135)); press(); moveTo(at(305, 160)); moveTo(at(330, 185)); release() }
            key { keyUp(Key.ShiftLeft) }
        }
        settle()
        val scaled = document.active.place
        assertEquals(180.0, scaled.x, 0.0)
        assertEquals(85.0, scaled.y, 0.0)
        assertEquals(150.0, scaled.w, 2.0)
        assertEquals(100.0, scaled.h, 2.0)
    }

    @Test
    fun strokesAndFillsLandWhereTheyArePaintedOnAMovedAndScaledLayer() {
        show(Tool.MOVE)
        pressLayer("Paste image")
        document.setPlace(1, LRect(200.0, 100.0, 160.0, 80.0))
        val layered = shown()
        model.selectTool(Tool.BRUSH)
        model.changeSettings(ToolSettings(sizeMode = SizeMode.IMAGE, sizeImage = 20f, hardness = 1f, color = BLUE))
        rule.waitForIdle()
        drag(180, 140, 260, 140)
        rule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); document.active.surface.width == 160 && shown()[140 * 400 + 250] == BLUE }
        settle()
        assertEquals("not beside the layer", layered[140 * 400 + 190], shown()[140 * 400 + 190])
        assertEquals(RED, shown()[170 * 400 + 250])

        model.selectTool(Tool.HEAL)
        model.changeSettings(ToolSettings(sizeMode = SizeMode.IMAGE, sizeImage = 40f, healStrength = 1f))
        rule.waitForIdle()
        drag(205, 140, 262, 140)
        rule.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); shown()[140 * 400 + 250] == RED }
        settle()
        undo()
        undo()
        assertEquals("one stroke, one step", 100, document.active.surface.width)
        assertArrayEquals(layered, shown())
    }

    private companion object {
        const val RED = 0xFFFF0000.toInt()
        const val BLUE = 0xFF0000FF.toInt()
    }
}
