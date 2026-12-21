package com.patchbrush.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import core.Point
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The pictures in docs/images. scripts/docs-screenshots.sh saves them there. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h1000dp-mdpi")
class DocsScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val model = testModel()
    private val canvas get() = model.canvas

    private val phone = DpSize(400.dp, 800.dp)
    private val tablet = DpSize(700.dp, 900.dp)
    private val desktop = DpSize(1280.dp, 800.dp)

    private fun show(tool: Tool, layout: EditorLayout, size: DpSize) {
        canvas.show(landscape())
        model.selectTool(tool)
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(size).testTag("window")) {
                    EditorShell(ui, canvas, model, layout, EditorActions(
                        selectTool = model::selectTool, changeSettings = model::changeSettings, undo = model::undo, redo = model::redo,
                        applyMask = model::applyMask, clearMask = model::clearMask, fillSelection = model::fillSelection,
                        deselect = model::deselect, setSelectionMode = model::setSelectionMode, clearSelection = model::clearSelection,
                        invertSelection = model::invertSelection, selectAll = model::selectAll,
                        applyCrop = model::applyCrop, cancelCrop = model::resetCrop, turn = model::turn,
                        setActiveLayer = model::setActiveLayer, setLayerVisible = model::setLayerVisible,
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

    private fun drag(vararg points: Pair<Int, Int>) {
        rule.onNodeWithTag("canvas").performTouchInput {
            advanceEventTime(1_000)
            down(at(points[0].first, points[0].second))
            for ((x, y) in points.drop(1)) moveTo(at(x, y))
            up()
        }
        settle()
    }

    private fun options() = rule.onNodeWithContentDescription("Show tool options").performClick().also { settle() }

    private fun save(name: String) = rule.activity.draw(rule.onNodeWithTag("window")).saveScreenshot(name)

    /** Marks the wire in [landscape] for Smart Patch, without filling it yet. */
    private fun markWire() {
        model.changeSettings(model.ui.value.settings.copy(autoApply = false))
        settle()
        drag(*(0..600 step 50).map { it to wireY(it) }.toTypedArray())
        assertTrue("the mark waits for Apply", canvas.mask.isNotEmpty())
    }

    @Test
    fun desktop() {
        show(Tool.HEAL, EditorLayout.EXPANDED, desktop)
        markWire()
        rule.onNodeWithText("Apply").assertExists()
        save("editor-desktop")
    }

    @Test
    fun phone() {
        show(Tool.BRUSH, EditorLayout.COMPACT, phone)
        options()
        rule.onNodeWithText("Hardness").assertExists()
        save("editor-phone")
    }

    @Test
    fun smartPatchOnAPhone() {
        show(Tool.HEAL, EditorLayout.COMPACT, phone)
        markWire()
        options()
        rule.onNodeWithText("Search area").assertExists()
        save("smart-patch")
    }

    @Test
    fun selectionOnATablet() {
        show(Tool.RECTANGLE, EditorLayout.MEDIUM, tablet)
        drag(420 to 150, 520 to 240)
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.ui.value.selectionPresent
        }
        options()
        rule.onNodeWithText("Invert").assertExists()
        save("selection")
    }

    @Test
    fun crop() {
        show(Tool.CROP, EditorLayout.MEDIUM, tablet)
        options()
        rule.onNodeWithText("16:9").performScrollTo().performClick()
        settle()
        save("crop")
    }

    @Test
    fun shortcuts() {
        show(Tool.BRUSH, EditorLayout.EXPANDED, desktop)
        rule.onNode(hasText("Save menu") or hasContentDescription("Save menu")).performClick()
        rule.onNodeWithText("Keyboard shortcuts").performScrollTo().performClick()
        settle()
        rule.onNodeWithText("Ctrl+Z").assertExists()
        save("shortcuts")
    }
}

internal fun wireY(x: Int) = 120 - x / 12 + (x - 300) * (x - 300) / 3000

/** Sky, sun, hills and a wire across the sky to remove. */
internal fun landscape(width: Int = 600, height: Int = 400): EditorImage {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val c = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(0f, 0f, 0f, height * 0.7f, Color.rgb(70, 130, 200), Color.rgb(250, 210, 160), Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    paint.shader = null
    paint.color = Color.rgb(255, 236, 180)
    c.drawCircle(width * 0.72f, height * 0.42f, 34f, paint)
    fun hill(color: Int, top: Float, bend: Float) {
        paint.color = color
        c.drawPath(Path().apply {
            moveTo(0f, top)
            cubicTo(width * 0.3f, top - bend, width * 0.6f, top + bend, width.toFloat(), top - bend / 2)
            lineTo(width.toFloat(), height.toFloat())
            lineTo(0f, height.toFloat())
            close()
        }, paint)
    }
    hill(Color.rgb(90, 120, 110), height * 0.62f, 60f)
    hill(Color.rgb(60, 100, 60), height * 0.75f, 40f)
    hill(Color.rgb(40, 75, 40), height * 0.88f, 30f)
    paint.color = Color.rgb(35, 35, 40)
    paint.strokeWidth = 3f
    for (x in 0 until width step 10) c.drawLine(x.toFloat(), wireY(x).toFloat(), x + 10f, wireY(x + 10).toFloat(), paint)
    return EditorImage(bitmap, width, height)
}
