package com.patchbrush.neuraltest

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.patchbrush.editor.EditorImage
import com.patchbrush.editor.draw
import core.inpaint.Stroke
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PaintedPhotoTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aStrokeLandsOnTheObjectUnderTheFinger() {
        val bitmap = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        Canvas(bitmap).drawRect(700f, 500f, 900f, 700f, Paint().apply { color = Color.RED })
        // Opened at half the size of the file, like a photo that needs too much memory.
        val photo = EditorImage(bitmap, 2000, 1600)
        val strokes = mutableListOf<Stroke>()
        compose.setContent { Box(Modifier.width(250.dp).testTag("photo")) { PaintedPhoto(photo, emptyList(), 0.05f, true) { strokes += it } } }
        val node = compose.onNodeWithTag("photo")
        val shown = compose.activity.draw(node)
        assertEquals(Color.RED, shown.getPixel(shown.width * 8 / 10, shown.height * 6 / 8))
        assertEquals(Color.GRAY, shown.getPixel(shown.width / 10, shown.height / 8))

        node.performTouchInput {
            down(Offset(width * 0.2f, height * 0.75f))
            moveTo(Offset(width * 0.5f, height * 0.75f))
            moveTo(Offset(width * 0.8f, height * 0.75f))
            up()
        }
        val end = strokes.single().points.last()
        assertEquals(800.0, end.x, 5.0)
        assertEquals(600.0, end.y, 5.0)
        assertEquals(50.0, strokes.single().diameter, 0.01)
    }
}
