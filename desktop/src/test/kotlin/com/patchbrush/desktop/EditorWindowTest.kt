package com.patchbrush.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.patchbrush.editor.CanvasState
import com.patchbrush.editor.EditorActions
import com.patchbrush.editor.EditorShell
import com.patchbrush.editor.EditorTheme
import com.patchbrush.editor.EditorUiState
import com.patchbrush.editor.HeldKeys
import com.patchbrush.editor.Tool
import com.patchbrush.editor.ToolInput
import com.patchbrush.editor.editorLayout
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class EditorWindowTest {
    @get:Rule
    val folder = TemporaryFolder()

    private object NoInput : ToolInput {
        override fun down(x: Float, y: Float, keys: HeldKeys, pressure: Float, eraser: Boolean) = Unit
        override fun move(x: Float, y: Float, pressure: Float) = Unit
        override fun up(x: Float, y: Float) = Unit
        override fun cancel() = Unit
    }

    @Test
    fun theEditorShowsAnOpenedImage() {
        val input = folder.newFile("in.png")
        ImageIO.write(BufferedImage(320, 200, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until 320) for (y in 0 until 200) setRGB(x, y, 0x3366CC) }, "png", input)
        val canvas = CanvasState()
        canvas.show(runBlocking { loadImage(input) }, null)
        val scene = ImageComposeScene(1280, 800, Density(1f)) {
            EditorTheme {
                Surface(Modifier.fillMaxSize()) {
                    EditorShell(EditorUiState(tool = Tool.BRUSH), canvas, NoInput, editorLayout(1280.dp), EditorActions())
                }
            }
        }
        // The first frames lay out the canvas, the next ones fit the image into it.
        repeat(3) { scene.render(it * 16_000_000L) }
        val shot = scene.render(100_000_000L)
        scene.close()
        System.getProperty("screenshotDir")?.let { File(it, "desktop-editor.png").writeBytes(shot.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        val bitmap = Bitmap.makeFromImage(shot)
        val shown = (0 until 1280 step 4).sumOf { x -> (0 until 800 step 4).count { y -> bitmap.getColor(x, y) == 0xFF3366CC.toInt() } }
        // The image fills most of the area between the bars, at least its own size at 100 %.
        assertTrue("$shown of 64000 sampled pixels show the image", shown > 320 * 200 / 16)
    }
}
