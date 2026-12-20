package com.patchbrush.neuraltest

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.ToolSettings
import com.patchbrush.editor.loadImage
import com.patchbrush.migan.ImageModel
import core.Point
import core.inpaint.NEURAL_SIDE
import core.inpaint.Stroke
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Fills with one color, from -1 to 1. */
private class FlatModel(private val value: Float, private val fails: Boolean = false) : ImageModel {
    var closed = false
    override fun isFullyOnGpu() = true
    override fun run(input: FloatArray): FloatArray {
        check(!fails) { "no GPU" }
        return FloatArray(3 * NEURAL_SIDE * NEURAL_SIDE) { value }
    }
    override fun close() {
        closed = true
    }
}

@RunWith(RobolectricTestRunner::class)
class NeuralFillsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<NeuralTestActivity>()

    private fun compare(strokes: List<Stroke>, modelFirst: Boolean) = runBlocking {
        val bitmap = Bitmap.createBitmap(900, 700, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        Canvas(bitmap).drawRect(440f, 340f, 460f, 360f, Paint().apply { color = Color.RED })
        val file = folder.newFile().apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val document = loadImage(compose.activity.contentResolver, Uri.fromFile(file)).document
        compareEngines(document, strokes, ToolSettings(), PatchMatchInpainter(), FlatModel(1f), modelFirst)
    }

    @Test
    fun bothEnginesFillTheSameHoleAndNothingElse() {
        val strokes = listOf(Stroke(listOf(Point(450.0, 350.0), Point(451.0, 350.0)), 60.0))
        val comparison = compare(strokes, modelFirst = true)!!
        assertEquals(listOf(Engine.NEURAL, Engine.TEXTURE), comparison.fills.map { it.engine })
        assertEquals(listOf(Engine.TEXTURE, Engine.NEURAL), compare(strokes, modelFirst = false)!!.fills.map { it.engine })
        val (neural, texture) = comparison.fills.map { it.picture }
        assertEquals(listOf(512, 512), listOf(neural.width, neural.height))
        assertEquals(Color.WHITE, neural.getPixel(256, 256))
        assertEquals(Color.GRAY, texture.getPixel(256, 256))
        for (picture in listOf(neural, texture)) for ((x, y) in listOf(0 to 0, 511 to 511, 220 to 256, 256 to 292)) {
            assertEquals("$x, $y", Color.GRAY, picture.getPixel(x, y))
        }
    }

    @Test
    fun strokesOutsideThePhotoGiveNoComparison() {
        assertEquals(null, compare(listOf(Stroke(listOf(Point(-500.0, -500.0)), 10.0)), modelFirst = true))
    }

    @Test
    fun theReportHasTheMemoryPeakAndTheError() {
        val model = FlatModel(-1f)
        var calls = 0
        val report = runBlocking { measureModel({ model }) { if (calls++ == 0) 100 * 1024 else 250 * 1024 } }
        assertEquals(150, report.extraMegabytes)
        assertTrue("${report.error}", report.error > 80)
        assertTrue(report.fullyOnGpu && model.closed)
    }

    @Test
    fun aModelThatFailsIsClosed() {
        val model = FlatModel(0f, fails = true)
        assertThrows(IllegalStateException::class.java) { runBlocking { measureModel({ model }) { 0 } } }
        assertTrue(model.closed)
    }

    @Test
    fun theScreenOffersToMeasureAndToChooseAPhoto() {
        compose.onNodeWithText("Measure model").assertIsDisplayed()
        compose.onNodeWithText("Choose photo").assertIsDisplayed()
    }
}
