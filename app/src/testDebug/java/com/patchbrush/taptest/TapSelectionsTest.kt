package com.patchbrush.taptest

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.ToolSettings
import com.patchbrush.editor.draw
import com.patchbrush.editor.loadImage
import com.patchbrush.migan.ImageModel
import core.Point
import core.mask.TAP_SIDE
import core.mask.maskBounds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Selects everything with little green on the side where the tap is. Robolectric swaps red and blue on Linux. */
private class LittleGreenModel : ImageModel {
    var closed = false
    override fun isFullyOnGpu() = false
    override fun run(input: FloatArray): FloatArray {
        val tap = (0 until TAP_SIDE * TAP_SIDE).first { input[it * 4 + 3] != 0f } % TAP_SIDE
        return FloatArray(TAP_SIDE * TAP_SIDE) {
            if (input[it * 4 + 1] < 0.3f && (it % TAP_SIDE < TAP_SIDE / 2) == (tap < TAP_SIDE / 2)) 1f else 0f
        }
    }
    override fun close() {
        closed = true
    }
}

@RunWith(RobolectricTestRunner::class)
class TapSelectionsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<TapTestActivity>()

    private fun photo() = runBlocking {
        val bitmap = Bitmap.createBitmap(700, 500, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        val red = Paint().apply { color = Color.RED }
        Canvas(bitmap).apply {
            drawRect(100f, 200f, 160f, 260f, red)
            drawRect(500f, 200f, 560f, 260f, red)
        }
        val file = folder.newFile().apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        loadImage(compose.activity.contentResolver, Uri.fromFile(file))
    }

    @Test
    fun anotherTapAddsToTheSelectionAndTheObjectCanBeFilled() {
        val document = photo().document
        val first = addObject(document, null, Point(130.0, 230.0), LittleGreenModel())
        val found = maskBounds(first, 700, 500)!!
        assertTrue("$found", found.x in 96..100 && found.w in 60..68 && found.y in 196..200 && found.h in 60..68)
        val both = addObject(document, first, Point(530.0, 230.0), LittleGreenModel())
        val all = maskBounds(both, 700, 500)!!
        assertTrue("$all", all.x == found.x && all.x + all.w in 560..564)

        val filled = runBlocking { fillSelected(document, both, ToolSettings(), PatchMatchInpainter()) }!!
        for (x in 0 until filled.width step 5) for (y in 0 until filled.height step 5) assertEquals("$x, $y", Color.GRAY, filled.getPixel(x, y))
        assertEquals(null, runBlocking { fillSelected(document, ByteArray(700 * 500), ToolSettings(), PatchMatchInpainter()) })
    }

    @Test
    fun aTapLandsOnTheObjectUnderTheFingerAndTheSelectionIsMagenta() {
        val photo = photo()
        val taps = mutableListOf<Point>()
        val mask = ByteArray(700 * 500) { if (it % 700 in 500 until 560 && it / 700 in 200 until 260) 1 else 0 }
        compose.activity.setContent { Box(Modifier.width(350.dp).testTag("photo")) { TappedPhoto(photo, shownMask(mask, 700, 500), true) { taps += it } } }
        val node = compose.onNodeWithTag("photo")
        node.performTouchInput {
            down(Offset(width * 530f / 700, height * 230f / 500))
            up()
        }
        compose.waitUntil { taps.isNotEmpty() }
        assertEquals(530.0, taps.single().x, 3.0)
        assertEquals(230.0, taps.single().y, 3.0)
        val shown = compose.activity.draw(node)
        fun at(x: Int, y: Int) = shown.getPixel(shown.width * x / 700, shown.height * y / 500)
        assertEquals(Color.RED, at(130, 230))
        assertTrue(Color.blue(at(530, 230)) > 100 && Color.green(at(530, 230)) == 0)
        assertEquals(Color.GRAY, at(350, 100))
    }

    @Test
    fun theReportHasTheMaskOfTheDisc() {
        val model = LittleGreenModel()
        val report = runBlocking { measureTaps { model } }
        val disc = maskBounds(report.mask, 1500, 1500)!!
        assertTrue("$disc", disc.h in 590..605)
        assertTrue(model.closed && report.medianSeconds > 0)
    }

    @Test
    fun theScreenOffersToMeasureAndToChooseAPhoto() {
        compose.onNodeWithText("Measure model").assertIsDisplayed()
        compose.onNodeWithText("Choose photo").assertIsDisplayed()
    }
}
