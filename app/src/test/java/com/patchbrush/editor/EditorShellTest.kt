package com.patchbrush.editor

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1800dp-h1000dp-mdpi")
class EditorShellTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var layout by mutableStateOf(EditorLayout.COMPACT)
    private var ui by mutableStateOf(EditorUiState())
    private var exits = 0
    private var saves = 0
    private val model = testModel()

    private val sizes = mapOf(
        EditorLayout.COMPACT to DpSize(400.dp, 800.dp),
        EditorLayout.MEDIUM to DpSize(700.dp, 900.dp),
        EditorLayout.EXPANDED to DpSize(1280.dp, 800.dp),
        EditorLayout.EXTRA_LARGE to DpSize(1800.dp, 1000.dp),
    )

    private fun show(tool: Tool = Tool.PAN) {
        model.canvas.show(testImage())
        ui = ui.copy(tool = tool)
        rule.setContent {
            EditorTheme {
                Box(Modifier.requiredSize(sizes.getValue(layout)).testTag("window")) {
                    EditorShell(
                        ui, model.canvas, model, layout,
                        EditorActions(
                            selectTool = { ui = ui.copy(tool = it) },
                            changeSettings = { ui = ui.copy(settings = it) },
                            save = { saves++ },
                            exit = { exits++ },
                        ),
                    )
                }
            }
        }
    }

    private fun screenshot(name: String) = rule.activity.draw(rule.onNodeWithTag("window")).saveScreenshot(name)

    @Test
    fun everyToolIsSelectedByTapInEveryLayout() {
        show()
        for (l in EditorLayout.entries) {
            layout = l
            for (tool in listOf(Tool.MOVE, Tool.CROP, Tool.EYEDROPPER, Tool.CLONE, Tool.WET, Tool.ERASER, Tool.BRUSH, Tool.HEAL)) {
                rule.onNodeWithTag("tool-${tool.name}").performScrollTo().performClick()
                rule.onNodeWithTag("tool-${tool.name}").assertIsSelected()
                assertEquals(tool, ui.tool)
            }
            rule.onNodeWithTag("tool-SELECT").performScrollTo().performClick()
            rule.onNodeWithTag("tool-SELECT").assertIsSelected()
            for ((name, tool) in listOf("Wand" to Tool.WAND, "Lasso" to Tool.LASSO, "Rectangle" to Tool.RECTANGLE)) {
                rule.onNodeWithText(name).performClick()
                assertEquals(tool, ui.tool)
            }
            rule.onNodeWithTag("tool-PAN").assertDoesNotExist()
        }
    }

    @Test
    fun selectComesBackToTheKindUsedLast() {
        show()
        rule.onNodeWithTag("tool-SELECT").performScrollTo().performClick()
        rule.onNodeWithText("Lasso").performClick()
        rule.onNodeWithTag("tool-BRUSH").performScrollTo().performClick()
        rule.onNodeWithTag("tool-SELECT").performScrollTo().performClick()
        assertEquals(Tool.LASSO, ui.tool)
    }

    @Test
    fun theToolbarCanBeReorderedAndToolsHidden() {
        show()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Edit toolbar").performClick()
        rule.onNodeWithContentDescription("Move Brush up").performClick()
        rule.onNodeWithContentDescription("Show Wet").performClick()
        rule.onNodeWithText("Close").performClick()

        assertEquals(listOf(RailItem.BRUSH, RailItem.HEAL), ui.settings.railOrder.take(2))
        rule.onNodeWithTag("tool-WET").assertDoesNotExist()
        val brush = rule.onNodeWithTag("tool-BRUSH").fetchSemanticsNode().boundsInRoot.left
        val heal = rule.onNodeWithTag("tool-HEAL").fetchSemanticsNode().boundsInRoot.left
        assertTrue("Brush comes first", brush < heal)
    }

    @Test
    fun controlsAreAtLeast48DpAndNamed() {
        show()
        val interactive = hasClickAction() or SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)
        for (l in EditorLayout.entries) {
            layout = l
            rule.waitForIdle()
            if (l == EditorLayout.COMPACT) rule.onNodeWithContentDescription("Show tool options").performClick()
            for (tool in Tool.entries) {
                ui = ui.copy(tool = tool)
                rule.waitForIdle()
                screenshot("$l-$tool".lowercase())
                val nodes = rule.onAllNodes(interactive).fetchSemanticsNodes()
                assertTrue("$l $tool has ${nodes.size} controls", nodes.size > 12)
                for (node in nodes) {
                    val names = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                    val bounds = node.touchBoundsInRoot
                    assertTrue("$l $tool: a control at $bounds has no name", names.any { it.isNotBlank() })
                    // Touch bounds are cut at the edge of a scrolled container, and a slider draws 44 dp
                    // inside the 48 dp it reserves, so the reserved size counts too.
                    val height = maxOf(bounds.height, node.layoutInfo.height.toFloat())
                    val width = maxOf(bounds.width, node.layoutInfo.width.toFloat())
                    assertTrue("$l $tool: $names is $width x $height dp", width >= 48 && height >= 48)
                }
            }
        }
    }

    @Test
    fun slidersReactToTouchesInTheirWhole48Dp() {
        show(Tool.HEAL)
        rule.onNodeWithContentDescription("Show tool options").performClick()
        val before = ui.settings.size
        rule.onNodeWithContentDescription("Size").performTouchInput { click(Offset(width * 0.8f, -1.5f)) }
        // The slider is logarithmic: 80% of the way is about 70 dp.
        assertTrue("size stayed $before", ui.settings.size > before * 2)
    }

    @Test
    fun undoRedoAndSaveAreDisabledWithoutChanges() {
        show()
        rule.onNodeWithContentDescription("Undo").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Redo").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Save").assertIsNotEnabled()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Save as").assertIsNotEnabled()
    }

    private fun stateOf(node: androidx.compose.ui.test.SemanticsNodeInteraction) =
        node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    @Test
    fun aTalkBackTapOnCompareTurnsTheOriginalOnAndOff() {
        show()
        val compare = rule.onNodeWithContentDescription("Hold to compare")
        compare.performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle { assertTrue(model.canvas.comparing) }
        assertEquals("Showing the original", stateOf(compare))
        compare.performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle { assertTrue(!model.canvas.comparing) }
        assertEquals(null, stateOf(compare))
    }

    @Test
    fun theCanvasTellsItsZoomAndZoomsWithoutGestures() {
        show()
        rule.waitForIdle()
        zoomTo(1.0)
        val canvas = rule.onNodeWithTag("canvas")
        assertEquals("400 by 300 pixels, zoom 100%", stateOf(canvas))
        val actions = canvas.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Zoom in", "Zoom out", "Fit the image", "Menu"), actions.map { it.label })
        rule.runOnIdle { actions[0].action() }
        assertEquals(ZOOM_STEP.toDouble(), model.canvas.view.scale, 1e-4)
        assertEquals("400 by 300 pixels, zoom 115%", stateOf(canvas))
    }

    @Test
    fun slidersSayTheirValueAndChoicesAreRadioButtons() {
        layout = EditorLayout.EXTRA_LARGE
        ui = ui.copy(settings = ToolSettings(sizeScreen = 24f, sizeImage = 40f, sizeMode = SizeMode.SCREEN))
        show(Tool.BRUSH)
        assertEquals("24 dp", stateOf(rule.onNodeWithContentDescription("Size")))
        assertEquals("24 dp", stateOf(rule.onNodeWithContentDescription("Brush size")))
        val choice = rule.onNodeWithText("On screen").fetchSemanticsNode().config
        assertEquals(Role.RadioButton, choice[SemanticsProperties.Role])
        assertEquals(true, choice[SemanticsProperties.Selected])
    }

    private fun zoomTo(scale: Double) {
        rule.runOnIdle { model.canvas.zoomBy((scale / model.canvas.view.scale).toFloat()) }
        assertEquals(scale, model.canvas.view.scale, 1e-4)
    }

    @Test
    fun theSizeShowsWhatItIsInTheOtherUnitAtThisZoom() {
        layout = EditorLayout.EXTRA_LARGE
        ui = ui.copy(settings = ToolSettings(sizeScreen = 24f, sizeImage = 40f, sizeMode = SizeMode.SCREEN))
        show(Tool.BRUSH)
        rule.waitForIdle()
        zoomTo(4.0)
        rule.onNodeWithText("6.0 px in the image at this zoom").assertExists()
        zoomTo(2.0)
        rule.onNodeWithText("12.0 px in the image at this zoom").assertExists()
        ui = ui.copy(settings = ui.settings.copy(sizeMode = SizeMode.IMAGE))
        rule.onNodeWithText("80.0 dp on screen at this zoom").assertExists()
    }

    @Test
    fun seldomUsedSettingsWaitUnderMoreSettings() {
        layout = EditorLayout.EXTRA_LARGE
        show(Tool.BRUSH)
        rule.onNodeWithContentDescription("Opacity").assertExists()
        rule.onNodeWithContentDescription("Flow").assertDoesNotExist()
        rule.onNodeWithText("Pen pressure sets the size").assertDoesNotExist()

        rule.onNodeWithText("More settings").performScrollTo().performClick()
        assertTrue(ui.settings.moreOptions)
        rule.onNodeWithContentDescription("Flow").assertExists()
        rule.onNodeWithText("Pen pressure sets the size").assertExists()

        rule.onNodeWithText("Fewer settings").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Flow").assertDoesNotExist()
    }

    @Test
    fun cutAndCopySitWithTheSelectionAndLayerActionsAreIcons() {
        layout = EditorLayout.EXTRA_LARGE
        show(Tool.RECTANGLE)
        rule.onNodeWithText("Cut").assertExists()
        rule.onNodeWithText("Copy").assertExists()
        for (label in listOf("Move up", "Move down", "Merge down", "Delete", "Paste image")) {
            rule.onNodeWithContentDescription(label).assertExists()
            rule.onNodeWithText(label).assertDoesNotExist()
        }
    }

    @Test
    fun theMenuExplainsHowToOpenPhotosByDefault() {
        show()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Open photos with Patchbrush").performScrollTo().performClick()
        rule.onNodeWithText("choose Patchbrush and then Always", substring = true).assertExists()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("choose Patchbrush and then Always", substring = true).assertDoesNotExist()
    }

    @Test
    fun theMenuShowsTheLicenceAndWhereToGetTheSource() {
        show()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("About Patchbrush").performScrollTo().performClick()
        rule.onNodeWithText("GNU General Public License, version 3 or any later version", substring = true).assertExists()
        rule.onNodeWithText("https://github.com/Sigura/patchbrush", substring = true).assertExists()
        rule.onNodeWithText("MI-GAN", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("https://github.com/Sigura/patchbrush", substring = true).assertDoesNotExist()
    }

    @Test
    fun withTheAiFillTheMenuShowsItsLicences() {
        ui = ui.copy(neuralFill = true)
        show()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("About Patchbrush").performScrollTo().performClick()
        rule.onNodeWithText("MI-GAN by Picsart AI Research", substring = true).assertExists()
        rule.onNodeWithText("Copyright (c) 2024 Picsart AI Research (PAIR)\n\nPermission is hereby granted", substring = true).assertExists()
        rule.onNodeWithText("Copyright (c) Microsoft Corporation\n\nPermission", substring = true).assertExists()
        rule.onAllNodesWithText("PROVIDED \"AS IS\", WITHOUT WARRANTY", substring = true).assertCountEquals(2)
    }

    @Test
    fun backAsksOnlyWhenThereAreUnsavedChanges() {
        show()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, exits)

        ui = ui.copy(dirty = true)
        rule.waitForIdle()
        fun systemBack() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        systemBack()
        rule.onNodeWithText("Save your changes?").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Save your changes?").assertDoesNotExist()
        assertEquals(1, exits)

        systemBack()
        rule.onNodeWithText("Save").performClick()
        assertEquals(1, saves)
        assertEquals(1, exits)

        systemBack()
        rule.onNodeWithText("Discard").performClick()
        assertEquals(2, exits)
    }

    @Test
    fun theMessageAboutRestoredChangesCanDiscardThem() {
        var discarded = 0
        rule.setContent {
            EditorTheme { MessageBar(Message(Res.string.restored, MessageAction.DISCARD), EditorActions(discardRestored = { discarded++ }), Modifier) }
        }
        rule.onNodeWithText("Discard").performClick()
        rule.waitForIdle()
        assertEquals(1, discarded)
    }
}
