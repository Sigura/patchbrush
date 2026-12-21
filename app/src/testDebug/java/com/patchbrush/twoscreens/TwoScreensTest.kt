package com.patchbrush.twoscreens

import android.app.Application
import android.app.Presentation
import android.hardware.display.DisplayManager
import android.os.Looper
import android.view.Display
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.Tool
import com.patchbrush.editor.testImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowDisplayManager

/** The hidden Display.TYPE_EXTERNAL. */
private const val EXTERNAL = 2

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h900dp-mdpi")
class TwoScreensTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val displays = ApplicationProvider.getApplicationContext<Application>().getSystemService(DisplayManager::class.java)

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test
    fun theCanvasMovesToAnExternalDisplayAndBack() {
        val controller = Robolectric.buildActivity(TwoScreensActivity::class.java).setup()
        val model = ViewModelProvider(controller.get())[EditorViewModel::class.java]
        model.canvas.show(testImage())
        rule.waitForIdle()
        // The options of the tool take room from the canvas, so the tool stays the same while the view is compared.
        rule.onNodeWithTag("tool-${Tool.BRUSH.name}").performScrollTo().performClick()
        // On a phone, Brush first offers to pick a colour from the image.
        rule.onNodeWithText("Skip").performClick()
        rule.waitForIdle()
        val onPhone = model.canvas.view

        val id = ShadowDisplayManager.addDisplay("w1280dp-h720dp-mdpi", EXTERNAL)
        shadowOf(displays.getDisplay(id)).setFlags(Display.FLAG_PRESENTATION)
        ShadowDisplayManager.changeDisplay(id, "w1280dp-h720dp-mdpi")
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
        val presentation = ShadowDialog.getLatestDialog() as Presentation
        assertEquals(id, presentation.display.displayId)
        assertTrue(presentation.isShowing)
        assertTrue("the image fits the larger display", model.canvas.view.scale > onPhone.scale)

        rule.onNodeWithTag("canvas").assertIsDisplayed().performTouchInput { swipe(center, center + Offset(100f, 0f)) }
        assertEquals(Tool.BRUSH, model.ui.value.tool)
        waitFor("the stroke") { model.ui.value.canUndo }

        controller.pause().stop()
        assertFalse("the canvas closes with the app", presentation.isShowing)
        controller.start().resume()
        rule.waitForIdle()
        assertTrue(ShadowDialog.getLatestDialog().isShowing)
        rule.onNodeWithTag("canvas").assertIsDisplayed()

        ShadowDisplayManager.removeDisplay(id)
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
        assertEquals(onPhone, model.canvas.view)
        assertTrue(model.ui.value.canUndo)
        rule.onNodeWithTag("canvas").assertIsDisplayed()
    }
}
