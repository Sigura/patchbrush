package com.patchbrush.editor

import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureScreenRoboImage
import core.Point
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The editor in a phone-sized window. Run with -Proborazzi=record; the pictures land in app/build/outputs/roborazzi. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp-mdpi")
class PhoneScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val model = testModel(store = testStore(pickOnSelect = true))
    private val canvas get() = model.canvas

    private fun show(tool: Tool, image: Boolean = true, recent: List<RecentImage> = emptyList()) {
        val picture = landscape()
        if (image) canvas.show(picture)
        model.selectTool(tool)
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(400.dp, 800.dp).testTag("window")) {
                    EditorShell(ui, canvas, model, EditorLayout.COMPACT, EditorActions(
                        selectTool = model::selectTool, changeSettings = model::changeSettings, undo = model::undo, redo = model::redo,
                        applyMask = model::applyMask, clearMask = model::clearMask, fillSelection = model::fillSelection,
                        deselect = model::deselect, setSelectionMode = model::setSelectionMode, clearSelection = model::clearSelection,
                        invertSelection = model::invertSelection, selectAll = model::selectAll, messageShown = model::messageShown,
                        setCompact = model::setCompact, startColorPick = model::startColorPick, skipColorPick = model::skipColorPick,
                        recentImages = { recent }, recentThumbnail = { _, _ -> picture.bitmap.asImageBitmap() },
                    ))
                }
            }
        }
        settle()
    }

    private fun settle() {
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            !model.ui.value.busy
        }
        rule.waitForIdle()
    }

    private fun at(x: Int, y: Int) = canvas.view.toScreen(Point(x.toDouble(), y.toDouble())).let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun capture(name: String) = captureScreenRoboImage("build/outputs/roborazzi/$name.png")

    @Test
    fun heal() {
        show(Tool.HEAL)
        capture("phone-heal")
    }

    @Test
    fun pickColorFirst() {
        show(Tool.BRUSH)
        capture("phone-pick-color")
    }

    @Test
    fun brushOptions() {
        show(Tool.BRUSH)
        model.skipColorPick()
        rule.onNodeWithContentDescription("Show tool options").performClick()
        settle()
        capture("phone-brush-options")
    }

    @Test
    fun whileDrawing() {
        show(Tool.BRUSH)
        model.skipColorPick()
        rule.onNodeWithTag("canvas").performTouchInput {
            advanceEventTime(1_000)
            down(at(100, 200))
            moveTo(at(250, 150))
            moveTo(at(400, 220))
        }
        settle()
        capture("phone-drawing")
        rule.onNodeWithTag("canvas").performTouchInput { up() }
        settle()
    }

    @Test
    fun pickingUnderTheFinger() {
        show(Tool.BRUSH)
        rule.onNodeWithTag("canvas").performTouchInput {
            advanceEventTime(1_000)
            down(at(300, 250))
            moveTo(at(310, 260))
        }
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            canvas.sampled != null
        }
        settle()
        capture("phone-picking")
        rule.onNodeWithTag("canvas").performTouchInput { up() }
        settle()
    }

    @Test
    fun drawingALine() {
        show(Tool.LINE)
        model.skipColorPick()
        model.changeSettings(model.ui.value.settings.withColor(0xFFD32F2F.toInt()))
        rule.onNodeWithTag("canvas").performTouchInput {
            advanceEventTime(1_000)
            down(at(100, 300))
            moveTo(at(250, 250))
            moveTo(at(420, 150))
        }
        settle()
        capture("phone-line")
        rule.onNodeWithTag("canvas").performTouchInput { up() }
        settle()
        capture("phone-line-done")
    }

    @Test
    fun selection() {
        show(Tool.RECTANGLE)
        rule.onNodeWithTag("canvas").performTouchInput {
            advanceEventTime(1_000)
            down(at(200, 100))
            moveTo(at(350, 250))
            up()
        }
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.ui.value.selectionPresent
        }
        settle()
        capture("phone-selection")
    }

    @Test
    fun saveMenu() {
        show(Tool.BRUSH)
        rule.onNode(hasContentDescription("More options")).performClick()
        settle()
        capture("phone-menu")
    }

    @Test
    fun fullScreen() {
        show(Tool.HEAL)
        rule.onNode(hasContentDescription("Full screen")).performClick()
        settle()
        capture("phone-full-screen")
    }

    @Test
    fun gesturesAndShortcuts() {
        show(Tool.HEAL)
        rule.onNode(hasContentDescription("More options")).performClick()
        rule.onNodeWithText("Gestures and shortcuts").performClick()
        settle()
        capture("phone-gestures")
    }

    @Test
    fun start() {
        val names = listOf("beach.jpg", "wire-over-the-hills.png", "IMG_2041.jpg", "scan.webp", "portrait.jpg")
        show(Tool.HEAL, image = false, recent = names.mapIndexed { i, name -> RecentImage(Uri.parse("content://test/$i"), name) })
        capture("phone-start")
    }

    @Test
    fun healOptions() {
        show(Tool.HEAL)
        rule.onNodeWithContentDescription("Show tool options").performClick()
        settle()
        capture("phone-heal-options")
    }

    @Test
    fun layers() {
        show(Tool.HEAL)
        rule.onNodeWithContentDescription("Layers").performClick()
        settle()
        capture("phone-layers")
    }

    @Test
    fun brushMoreSettings() {
        show(Tool.BRUSH)
        model.skipColorPick()
        rule.onNodeWithContentDescription("Show tool options").performClick()
        rule.onNodeWithText("More settings").performScrollTo().performClick()
        settle()
        capture("phone-brush-more")
    }
}
