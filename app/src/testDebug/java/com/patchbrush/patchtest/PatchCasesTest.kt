package com.patchbrush.patchtest

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.ToolSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class PatchCasesTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<PatchTestActivity>()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun picture(name: String, width: Int, height: Int, background: Int, spot: Int?) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(background) }
        if (spot != null) Canvas(bitmap).drawRect(60f, 40f, 72f, 52f, Paint().apply { color = spot })
        val format = if (name.endsWith(".png")) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        folder.newFile(name).outputStream().use { bitmap.compress(format, 100, it) }
    }

    private val previews by lazy { File(app.cacheDir, "previews").apply { mkdirs() } }

    private fun File.pixel(x: Int, y: Int) = BitmapFactory.decodeFile(path).getPixel(x, y)

    private fun cases() = pairCases(folder.root.listFiles().orEmpty().associate { it.name to Uri.fromFile(it) })

    private fun run(cases: List<PatchCase>) = runBlocking {
        cases.map { runCase(app.contentResolver, it, ToolSettings(), PatchMatchInpainter(), previews) }
    }

    @Test
    fun fillsTwoCasesAndReportsTheirTimes() {
        for (name in listOf("b-wall", "a-sky")) {
            picture("$name.jpg", 160, 120, Color.GRAY, Color.RED)
            picture("$name.mask.png", 160, 120, Color.BLACK, Color.WHITE)
        }
        val results = run(cases())
        assertEquals(listOf("a-sky", "b-wall"), results.map { it.name })
        for (result in results) {
            val done = result as CaseResult.Done
            assertTrue("${done.measured.millis} ms", done.measured.millis > 0)
            assertTrue("${done.measured.javaBytes} bytes", done.measured.javaBytes > 0)
            val x = 66 - done.area.x
            val y = 46 - done.area.y
            assertTrue("red before", Color.red(done.previews.input.pixel(x, y)) > 200)
            assertEquals(Color.WHITE, done.previews.mask.pixel(x, y))
            assertEquals("grey after", 128f, Color.red(done.previews.result.pixel(x, y)).toFloat(), 12f)
        }
        assertTrue(total(results), total(results).startsWith("Total: 2 of 2 filled, "))
    }

    @Test
    fun namesWhatIsWrongWithACase() {
        picture("empty.jpg", 160, 120, Color.GRAY, null)
        picture("empty.mask.png", 160, 120, Color.BLACK, null)
        picture("no-mask.jpg", 160, 120, Color.GRAY, null)
        picture("size.jpg", 160, 120, Color.GRAY, null)
        picture("size.mask.png", 80, 60, Color.WHITE, null)
        assertEquals(
            listOf("The mask has no white pixels", "no-mask.mask.png is missing", "The mask is 80 x 60, the photo 160 x 120"),
            run(cases()).map { (it as CaseResult.Failed).reason },
        )
    }

    @Test
    fun screenOffersToChooseAFolder() {
        compose.onNodeWithText("Choose folder").assertIsDisplayed()
    }
}
