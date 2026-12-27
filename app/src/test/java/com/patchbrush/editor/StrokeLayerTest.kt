package com.patchbrush.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import androidx.compose.ui.unit.IntSize
import core.Point
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

private const val RED = 0xFFFF0000.toInt()

/** [testImage] is 400 x 300 and shown at 100%, so screen and image pixels are the same. */
@RunWith(RobolectricTestRunner::class)
class StrokeLayerTest {
    private class FakeFront : FrontBuffer {
        lateinit var layer: StrokeLayer
        val screen: Bitmap = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val afterFrame = mutableListOf<() -> Unit>()
        var next: Ahead? = null
        override var isReady = true

        override fun render() = layer.draw(Canvas(screen))

        override fun clear() = screen.eraseColor(Color.TRANSPARENT)

        override fun afterWindowFrame(action: () -> Unit) {
            afterFrame += action
        }

        override fun ahead() = next

        fun endFrame() {
            afterFrame.toList().forEach { it() }
            afterFrame.clear()
        }

        val isEmpty get() = (0 until 300 step 5).all { y -> (0 until 400 step 5).all { x -> screen.getPixel(x, y) == 0 } }

        fun rows(x: Int) = (0 until 300).count { screen.getPixel(x, it) != 0 }
    }

    private val store = testStore()
    private val model = testModel(store = store)
    private val canvas = model.canvas
    private val image = testImage()
    private val front = FakeFront()

    @Before
    fun attach() {
        canvas.resize(IntSize(400, 300))
        canvas.show(image)
        canvas.layer = StrokeLayer(canvas, front).also { front.layer = it }
        canvas.penDown = true
        assertEquals(1.0, canvas.view.scale, 0.0)
    }

    private fun use(tool: Tool, change: ToolSettings.() -> ToolSettings = { this }) {
        model.selectTool(tool)
        val settings = ToolSettings(sizeMode = SizeMode.IMAGE, sizeImage = 40f, hardness = 1f, spacing = 0.05f, color = RED, autoApply = false).change()
        // The model loads the store when it is made, which would take back what changeSettings() did before.
        runBlocking { store.save(settings) }
        waitUntil { model.ui.value.settings == settings }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            check(System.nanoTime() < end) { "timed out" }
            Thread.sleep(5)
        }
    }

    private fun awaitStep() = waitUntil { model.ui.value.run { canUndo && !busy } && front.afterFrame.isNotEmpty() }

    @Test
    fun aBrushStrokeIsOnTheLayerUntilTheWindowHasDrawnIt() {
        use(Tool.BRUSH)
        val revision = canvas.revision
        model.down(50f, 150f)
        model.move(300f, 150f)
        waitUntil { front.screen.getPixel(290, 150) == RED }
        assertEquals("the window is not drawn", revision, canvas.revision)
        for (y in 0 until 300) {
            val shown = front.screen.getPixel(200, y)
            if (y in 130 until 170 || shown != 0) assertEquals("row $y", image.bitmap.getPixel(200, y), shown)
        }
        assertEquals("not much more than the stroke", 40f, front.rows(200).toFloat(), 6f)

        model.up(300f, 150f)
        awaitStep()
        assertTrue("now it is", canvas.revision > revision)
        assertEquals("still there", RED, front.screen.getPixel(200, 150))
        front.endFrame()
        assertTrue(front.isEmpty)
    }

    @Test
    fun theLayerShowsTheBackgroundWhereALayerIsErased() {
        val document = image.document
        document.addLayer("Copy", document.copyLayer(0, document.active.box, null))
        document.setVisible(0, false)
        use(Tool.ERASER)
        (canvas.layer as StrokeLayer).background = Color.BLUE
        model.down(50f, 150f)
        model.move(300f, 150f)
        waitUntil { front.screen.getPixel(200, 150) == Color.BLUE }
    }

    @Test
    fun theNextStrokeKeepsTheOneBeforeOnTheLayer() {
        use(Tool.BRUSH)
        model.down(50f, 50f)
        model.move(300f, 50f)
        model.up(300f, 50f)
        awaitStep()
        model.down(50f, 200f)
        front.endFrame()
        assertEquals(RED, front.screen.getPixel(200, 50))
        model.move(300f, 200f)
        waitUntil { front.screen.getPixel(200, 200) == RED }
        model.up(300f, 200f)
        awaitStep()
        front.endFrame()
        assertTrue(front.isEmpty)
    }

    @Test
    fun theHealMaskOnTheLayerFollowsThePressureAlsoInPlace() {
        use(Tool.HEAL) { copy(pressureMask = true) }
        model.down(50f, 150f, pressure = 0.25f)
        model.move(200f, 150f, pressure = 1f)
        model.move(350f, 150f, pressure = 0.25f)
        assertEquals(10f, front.rows(50).toFloat(), 2f)
        assertEquals(40f, front.rows(200).toFloat(), 2f)
        assertEquals(10f, front.rows(350).toFloat(), 2f)
        val color = front.screen.getPixel(200, 150)
        assertEquals("pieces do not add up", color, front.screen.getPixel(275, 150))

        model.press(1f)
        assertEquals(40f, front.rows(350).toFloat(), 2f)

        model.up(350f, 150f)
        assertNull(canvas.stroke)
        assertEquals(1, canvas.mask.size)
        front.endFrame()
        assertTrue(front.isEmpty)
    }

    @Test
    fun theExpectedEndIsOnlyOnTheLayer() {
        use(Tool.HEAL)
        front.next = Ahead(60f, 0f, 1f)
        model.down(50f, 150f)
        model.move(100f, 150f)
        assertTrue(front.rows(165) > 0)
        front.next = Ahead(-10f, 0f, 1f)
        model.move(110f, 150f)
        assertEquals("the old guess is gone", 0, front.rows(165))
        model.up(110f, 150f)
        assertEquals(listOf(50.0, 100.0, 110.0, 110.0), canvas.mask.single().points.map(Point::x))
    }

    @Test
    fun theWindowTakesOverWhenTheImageMoves() {
        use(Tool.BRUSH)
        model.down(50f, 150f)
        model.move(200f, 150f)
        waitUntil { front.screen.getPixel(190, 150) == RED }
        (canvas.layer as StrokeLayer).reset()
        assertTrue(front.isEmpty)
        val revision = canvas.revision
        model.move(300f, 150f)
        waitUntil { canvas.revision > revision }
        assertTrue(front.isEmpty)
        assertEquals(RED, image.bitmap.getPixel(290, 150))
        model.up(300f, 150f)
        waitUntil { model.ui.value.run { canUndo && !busy } }
    }

    @Test
    fun aCancelledStrokeLeavesTheLayer() {
        use(Tool.HEAL)
        model.down(50f, 150f)
        assertFalse(front.isEmpty)
        model.cancel()
        front.endFrame()
        assertTrue(front.isEmpty)
        assertTrue(canvas.mask.isEmpty())
    }

    @Test
    fun aFingerAndADeviceWithoutTheLayerDrawInTheWindow() {
        use(Tool.BRUSH)
        val revision = canvas.revision
        canvas.penDown = false
        model.down(50f, 150f)
        model.move(300f, 150f)
        waitUntil { canvas.revision > revision }
        model.cancel()
        canvas.penDown = true
        front.isReady = false
        use(Tool.HEAL)
        model.down(50f, 150f)
        assertNull(canvas.stroke!!.layer)
        assertTrue(front.isEmpty)
    }

    @Test
    fun aPausedBrushLineGetsWiderOnTheLayerWhenThePenIsPressedHarder() {
        use(Tool.BRUSH) { copy(pressureSize = true) }
        model.down(50f, 150f, pressure = 0.25f)
        model.move(200f, 150f, pressure = 0.25f)
        waitUntil { front.screen.getPixel(195, 150) == RED }
        fun red() = (0 until 300).count { front.screen.getPixel(200, it) == RED }
        assertTrue("${red()}", red() <= 12)
        model.press(1f)
        waitUntil { red() >= 38 }
        model.up(200f, 150f)
        awaitStep()
    }
}
