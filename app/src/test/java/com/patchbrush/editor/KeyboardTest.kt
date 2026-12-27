package com.patchbrush.editor

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.KeyInjectionScope
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.patchbrush.MainActivity
import core.Point
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowInputDevice

/** Every input device is a TV remote. Robolectric gives events no device unless a test sets one. */
@Implements(InputDevice::class)
class ShadowRemote : ShadowInputDevice() {
    @Implementation
    fun getKeyboardType() = InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-mdpi", shadows = [ShadowRemote::class])
class KeyboardTest {
    init {
        // In touch mode, which a real key press ends, buttons take no focus.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val inpainter = CountingInpainter()
    private val store = testStore().also { runBlocking { it.save(ToolSettings(tolerance = 50, pickOnSelect = false)) } }
    private val model = testModel(inpainter, store = store)
    private val canvas get() = model.canvas
    private val ui get() = model.ui.value
    private val image = testImage()
    private var saves = 0
    private var newWindows = 0

    private fun show(
        tool: Tool, openInNewWindow: (() -> Unit)? = null, openImage: () -> Unit = {}, exit: () -> Unit = {}, quit: (() -> Unit)? = null,
    ) {
        waitUntil { ui.settings.tolerance == 50 }
        canvas.show(image)
        model.selectTool(tool)
        rule.setContent {
            val state by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(1280.dp, 800.dp).testTag("window")) {
                    EditorShell(state, canvas, model, EditorLayout.EXPANDED, EditorActions(
                        selectTool = model::selectTool, changeSettings = model::changeSettings, undo = model::undo, redo = model::redo,
                        openInNewWindow = openInNewWindow, save = { saves++ }, cancelFill = model::cancelFill, fillSelection = model::fillSelection, deselect = model::deselect,
                        clearSelection = model::clearSelection, invertSelection = model::invertSelection, selectAll = model::selectAll,
                        applyCrop = model::applyCrop, cancelCrop = model::resetCrop, nudgeLayer = model::nudgeLayer, endNudge = model::endNudge,
                        openImage = openImage, exit = exit, quit = quit,
                    ))
                }
            }
        }
        rule.waitForIdle()
    }

    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun node() = rule.onNodeWithTag("canvas")

    private fun at(x: Double, y: Double) = canvas.view.toScreen(Point(x, y)).let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun keys(block: KeyInjectionScope.() -> Unit) {
        rule.onNodeWithTag("window").performKeyInput(block)
        rule.waitForIdle()
    }

    private fun press(key: Key, held: List<Key> = emptyList()) = keys {
        held.forEach { keyDown(it) }
        pressKey(key)
        held.forEach { keyUp(it) }
    }

    private fun press(key: Key, held: Key) = press(key, listOf(held))

    private fun idle() = waitUntil { !ui.busy }

    private fun select() {
        press(Key.A, Key.CtrlLeft)
        waitUntil { ui.selectionPresent }
        rule.waitForIdle()
    }

    private val place get() = image.document.active.place

    @Test
    fun noKeyHasTwoMeaningsInOneContext() {
        for ((context, shortcuts) in Shortcut.entries.groupBy { it.context }) {
            val all = shortcuts.flatMap { s -> (s.chords + s.also).map { Triple(it.key, it.ctrl, it.shift) } }
            assertEquals("$context", all.distinct(), all)
        }
    }

    @Test
    fun everyToolHasTheKeyOfTheBrief() {
        show(Tool.PAN)
        val brief = mapOf(
            Key.H to Tool.PAN, Key.B to Tool.BRUSH, Key.U to Tool.LINE, Key.E to Tool.ERASER, Key.R to Tool.WET, Key.S to Tool.CLONE, Key.J to Tool.HEAL,
            Key.I to Tool.EYEDROPPER, Key.C to Tool.CROP, Key.V to Tool.MOVE, Key.M to Tool.RECTANGLE, Key.L to Tool.LASSO, Key.W to Tool.WAND,
        )
        assertEquals(Tool.entries.toSet(), brief.values.toSet())
        for ((key, tool) in brief.entries.reversed()) {
            press(key)
            assertEquals(tool, ui.tool)
        }
        press(Key.B, Key.AltLeft)
        assertEquals("Alt+B is no shortcut", Tool.PAN, ui.tool)
    }

    @Test
    fun ctrlZUndoesAndBothRedoKeysRedo() {
        show(Tool.PAN)
        val before = image.pixels()
        select()
        press(Key.Delete)
        waitUntil { ui.canUndo && !ui.busy }
        val cleared = image.pixels()
        assertEquals(0, cleared[0])
        for (redo in listOf(listOf(Key.Z, Key.CtrlLeft, Key.ShiftLeft), listOf(Key.Y, Key.CtrlLeft))) {
            rule.waitForIdle()
            press(Key.Z, Key.CtrlLeft)
            waitUntil { ui.canRedo && !ui.busy }
            assertArrayEquals(before, image.pixels())
            rule.waitForIdle()
            press(redo.first(), redo.drop(1))
            waitUntil { ui.canUndo && !ui.busy }
            assertArrayEquals(cleared, image.pixels())
        }
    }

    @Test
    fun tabReachesUndoInTheMessageAfterAFillAndEnterPressesIt() {
        show(Tool.HEAL)
        rule.onNodeWithTag("canvas").requestFocus()
        fillMiddle(model, ::waitUntil)
        waitUntil { rule.onAllNodes(undoInMessage).fetchSemanticsNodes().isNotEmpty() }
        val undo = undoInMessage and isFocused()
        for (i in 1..5) if (rule.onAllNodes(undo).fetchSemanticsNodes().isEmpty()) press(Key.Tab)
        rule.onNode(undo).assertIsFocused()
        press(Key.Enter)
        waitUntil { ui.canRedo && !ui.canUndo && !ui.busy }
    }

    @Test
    fun ctrlSSavesOnlyChanges() {
        show(Tool.PAN)
        press(Key.S, Key.CtrlLeft)
        assertEquals(0, saves)
        assertEquals("S alone is the clone stamp", Tool.PAN, ui.tool)
        select()
        press(Key.Backspace)
        waitUntil { ui.dirty && !ui.busy }
        rule.waitForIdle()
        press(Key.S, Key.CtrlLeft)
        assertEquals(1, saves)
    }

    @Test
    fun escCancelsTheFillFirstAndThenTheSelection() {
        show(Tool.RECTANGLE)
        val before = image.pixels()
        node().performMouseInput { moveTo(at(100.0, 100.0)); press(); moveTo(at(150.0, 150.0)); release() }
        waitUntil { ui.selectionPresent }
        rule.waitForIdle()
        press(Key.Backspace, Key.ShiftLeft)
        waitUntil { inpainter.calls == 1 }
        rule.waitForIdle()
        press(Key.Escape)
        idle()
        rule.waitForIdle()
        assertArrayEquals(before, image.pixels())
        assertFalse(ui.canUndo)
        assertTrue("the selection stays", ui.selectionPresent)
        press(Key.Escape)
        assertNull(canvas.selection)
    }

    @Test
    fun escTakesBackTheStrokeUnderThePointerAndOtherKeysWait() {
        show(Tool.BRUSH)
        val before = image.pixels()
        node().performMouseInput { moveTo(at(100.0, 100.0)); press(); moveTo(at(150.0, 100.0)) }
        waitUntil { !before.contentEquals(image.pixels()) }
        press(Key.E)
        assertEquals(Tool.BRUSH, ui.tool)
        press(Key.Escape)
        node().performMouseInput { moveTo(at(200.0, 100.0)); release() }
        waitUntil { before.contentEquals(image.pixels()) }
        idle()
        assertFalse(ui.canUndo)
        press(Key.E)
        assertEquals(Tool.ERASER, ui.tool)
    }

    @Test
    fun enterAppliesTheCropAndEscResetsItBeforeItDeselects() {
        show(Tool.CROP)
        select()
        val full = canvas.crop!!
        canvas.crop = full.copy(w = 200.0, h = 100.0)
        press(Key.Escape)
        assertEquals(full, canvas.crop)
        assertTrue(ui.selectionPresent)
        press(Key.Escape)
        assertFalse(ui.selectionPresent)

        press(Key.Enter)
        assertFalse("nothing to cut off", ui.canUndo)
        canvas.crop = full.copy(w = 200.0, h = 100.0)
        press(Key.Enter)
        waitUntil { ui.canUndo && !ui.busy }
        assertEquals(200 to 100, image.document.width to image.document.height)
    }

    @Test
    fun arrowsMoveTheLayerAndAHeldKeyIsOneStep() {
        show(Tool.PAN)
        press(Key.DirectionRight)
        assertEquals("only with the move tool", 0.0, place.x, 0.0)
        press(Key.V)
        rule.onNodeWithTag("canvas").assertIsFocused()
        keys { keyDown(Key.DirectionRight); advanceEventTime(700); keyUp(Key.DirectionRight) }
        waitUntil { ui.canUndo && !ui.busy }
        assertTrue("repeats: ${place.x}", place.x > 1)
        rule.waitForIdle()
        press(Key.Z, Key.CtrlLeft)
        waitUntil { !ui.canUndo && !ui.busy }
        assertEquals(0.0, place.x, 0.0)

        // Pressed faster than the steps are made.
        keys { repeat(5) { pressKey(Key.DirectionDown) }; withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionLeft) } }
        waitUntil { place.x == -10.0 && place.y == 5.0 && !ui.busy }
        waitUntil { canvas.movedTo == null }
    }

    @Test
    fun anArrowReleasedWhileTheMiddleButtonPansStillEndsItsStep() {
        show(Tool.MOVE)
        keys { keyDown(Key.DirectionRight) }
        node().performMouseInput { moveTo(center); press(MouseButton.Tertiary); moveBy(Offset(20f, 0f)) }
        keys { keyUp(Key.DirectionRight) }
        node().performMouseInput { release(MouseButton.Tertiary) }
        waitUntil { ui.canUndo && !ui.busy }
        assertEquals(1.0, place.x, 0.0)
        assertNull(canvas.movedTo)
    }

    @Test
    fun theArrowsOfARemoteLeaveTheCanvas() {
        show(Tool.MOVE)
        node().assertIsFocused()
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val event = KeyEvent(now, now, action, KeyEvent.KEYCODE_DPAD_LEFT, 0)
            shadowOf(event as InputEvent).setDevice(Shadow.newInstanceOf(InputDevice::class.java))
            rule.runOnUiThread { rule.activity.dispatchKeyEvent(event) }
            assertNull(canvas.movedTo)
        }
        rule.waitForIdle()
        node().assertIsNotFocused()
    }

    @Test
    fun bracketsResizeTheBrushInItsUnit() {
        show(Tool.BRUSH)
        model.changeSettings(ui.settings.copy(sizeMode = SizeMode.IMAGE, sizeImage = 40f, sizeScreen = 20f))
        rule.waitForIdle()
        press(Key.RightBracket)
        assertEquals(44f, ui.settings.sizeImage)
        assertEquals(20f, ui.settings.sizeScreen)
        model.changeSettings(ui.settings.copy(sizeMode = SizeMode.SCREEN))
        rule.waitForIdle()
        press(Key.LeftBracket)
        assertEquals(18f, ui.settings.sizeScreen)
        assertEquals(44f, ui.settings.sizeImage)
    }

    @Test
    fun everyBrushSizeCanBeReachedAndLeft() {
        for (mode in SizeMode.entries) {
            var s = ToolSettings(sizeMode = mode).withSize(1f)
            val image = testImage(2000, 1500)
            assertEquals(1f, s.resized(larger = false, image).size)
            while (s.size < s.sizes(image).endInclusive) s = s.resized(larger = true, image).also { assertTrue("${s.size}", it.size > s.size) }
            assertEquals(s.sizes(image).endInclusive, s.resized(larger = true, image).size)
            while (s.size > 1f) s = s.resized(larger = false, image).also { assertTrue("${s.size}", it.size < s.size) }
        }
    }

    @Test
    fun backslashShowsTheOriginalWhileHeld() {
        show(Tool.PAN)
        keys { keyDown(Key.Backslash) }
        assertTrue(canvas.comparing)
        keys { keyUp(Key.Backslash) }
        assertFalse(canvas.comparing)
    }

    @Test
    fun zoomKeysKeepTheMiddleOfTheCanvas() {
        show(Tool.PAN)
        val size = node().fetchSemanticsNode().size
        fun middle() = canvas.toImage(size.width / 2f, size.height / 2f)
        val fit = canvas.view
        val centre = middle()
        press(Key.One, Key.CtrlLeft)
        assertEquals(1.0, canvas.view.scale, 1e-6)
        press(Key.Equals, Key.CtrlLeft)
        assertEquals(1.15, canvas.view.scale, 1e-6)
        assertEquals(centre.x, middle().x, 1e-3)
        assertEquals(centre.y, middle().y, 1e-3)
        press(Key.Minus, Key.CtrlLeft)
        assertEquals(1.0, canvas.view.scale, 1e-6)
        press(Key.Zero, Key.CtrlLeft)
        assertEquals(fit, canvas.view)
    }

    @Test
    fun plusMinusAndOneZoomWithoutCtrl() {
        show(Tool.PAN)
        press(Key.One)
        assertEquals(1.0, canvas.view.scale, 1e-6)
        press(Key.Equals)
        assertEquals(1.15, canvas.view.scale, 1e-6)
        press(Key.Minus)
        assertEquals(1.0, canvas.view.scale, 1e-6)
    }

    @Test
    fun f11TurnsFullScreenOnAndOffAndEscLeavesIt() {
        show(Tool.PAN)
        press(Key.F11)
        assertTrue(canvas.fullScreen)
        press(Key.F11)
        assertFalse(canvas.fullScreen)
        press(Key.F11)
        press(Key.Escape)
        assertFalse(canvas.fullScreen)
    }

    @Test
    fun ctrlOOpensAndCtrlWAndCtrlQDoNothingWithoutWindows() {
        var opened = 0
        var exits = 0
        show(Tool.PAN, openImage = { opened++ }, exit = { exits++ })
        press(Key.O, Key.CtrlLeft)
        assertEquals(1, opened)
        press(Key.W, Key.CtrlLeft)
        press(Key.Q, Key.CtrlLeft)
        assertEquals(0, exits)
    }

    @Test
    fun ctrlWClosesTheWindowAndCtrlQQuitsWhereTheAppHasWindows() {
        var exits = 0
        var quits = 0
        show(Tool.PAN, exit = { exits++ }, quit = { quits++ })
        press(Key.W, Key.CtrlLeft)
        assertEquals(1, exits)
        press(Key.Q, Key.CtrlLeft)
        assertEquals(1, quits)
    }

    @Test
    fun lettersTypedIntoATextFieldAreNoShortcuts() {
        var text by mutableStateOf("")
        var selected: Tool? = null
        val keys = ShortcutKeys(ui, canvas, model, EditorActions(selectTool = { selected = it }), canvasFocused = false, {}, { it() }, {})
        rule.setContent {
            Box(Modifier.onKeyEvent(keys::onKey)) { BasicTextField(text, { text = it }, Modifier.testTag("field")) }
        }
        rule.onNodeWithTag("field").requestFocus()
        rule.onNodeWithTag("field").performKeyInput { pressKey(Key.B) }
        assertNull(selected)
        assertEquals("b", text)
    }

    @Test
    fun tabReachesTheRailTheOptionsAndTheLayers() {
        show(Tool.BRUSH)
        node().assertIsFocused()
        val missing = mutableMapOf(
            "a tool" to hasTestTag("tool-SELECT"), "an option" to hasContentDescription("Hardness"), "a layer" to hasTestTag("layer-0"),
            "the top bar" to hasContentDescription("More options"),
        )
        var plain = 0
        repeat(80) {
            press(Key.Tab)
            missing.entries.removeAll { (_, matcher) -> rule.onAllNodes(matcher and isFocused()).fetchSemanticsNodes().isNotEmpty() }
            if (rule.onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty()) plain++
        }
        assertEquals(emptySet<String>(), missing.keys)
        assertEquals("the focus is always somewhere", 0, plain)
    }

    @Test
    fun theFocusedControlHasARing() {
        show(Tool.BRUSH)
        val tool = rule.onNodeWithTag("tool-SELECT")
        val without = rule.activity.draw(tool)
        tool.requestFocus()
        rule.waitForIdle()
        val with = rule.activity.draw(tool)
        rule.activity.draw(rule.onNodeWithTag("window")).saveScreenshot("keyboard-focus")
        assertNotEquals(without.getPixel(without.width / 2, 1), with.getPixel(with.width / 2, 1))
        press(Key.E)
        assertEquals(Tool.ERASER, ui.tool)
        node().assertIsFocused()
    }

    @Test
    fun keysStillWorkAfterTheFocusedControlDisappears() {
        show(Tool.WAND)
        rule.onNodeWithContentDescription("Tolerance").requestFocus()
        rule.runOnUiThread { model.selectTool(Tool.PAN) }
        rule.waitForIdle()
        press(Key.B)
        assertEquals(Tool.BRUSH, ui.tool)
    }

    @Test
    fun buttonsWithTextShowTheirKeyInATooltip() {
        show(Tool.PAN)
        select()
        press(Key.Delete)
        waitUntil { ui.canUndo && !ui.busy }
        rule.waitForIdle()
        rule.onNode(hasText("Undo") and hasClickAction()).performMouseInput { moveTo(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithText("Undo (Ctrl+Z)").assertExists()
    }

    @Test
    fun theQuestionMarkOpensTheList() {
        show(Tool.PAN)
        press(Key.Slash, Key.ShiftLeft)
        rule.onNodeWithText("Ctrl+Shift+Z, Ctrl+Y").assertExists()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("Ctrl+Shift+Z, Ctrl+Y").assertDoesNotExist()
    }

    @Test
    fun ctrlNOpensANewWindow() {
        show(Tool.PAN, openInNewWindow = { newWindows++ })
        press(Key.N, Key.CtrlLeft)
        assertEquals(1, newWindows)
        press(Key.Slash, Key.ShiftLeft)
        rule.onNodeWithText("Ctrl+N").assertExists()
    }

    @Test
    fun theListLeavesOutCtrlNWhereNoWindowCanOpen() {
        show(Tool.PAN)
        press(Key.N, Key.CtrlLeft)
        press(Key.Slash, Key.ShiftLeft)
        rule.onNodeWithText("Ctrl+Z").assertExists()
        rule.onNodeWithText("Ctrl+N").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp-mdpi")
    fun theSystemHelperLeavesOutCtrlNInANarrowWindow() {
        val groups = mutableListOf<KeyboardShortcutGroup>()
        Robolectric.buildActivity(MainActivity::class.java).setup().use { it.get().onProvideKeyboardShortcuts(groups, null, 0) }
        val labels = groups.flatMap { it.items }.map { it.label.toString() }
        assertTrue("Undo" in labels)
        assertFalse("Open in new window" in labels)
    }

    @Test
    fun theSystemHelperGetsTheSameTable() {
        val groups = mutableListOf<KeyboardShortcutGroup>()
        Robolectric.buildActivity(MainActivity::class.java).setup().use { it.get().onProvideKeyboardShortcuts(groups, null, 0) }
        assertEquals(listOf("Tools", "Edit", "View"), groups.map { it.label.toString() })
        // A phone has no windows of the app's own to close or quit.
        val listed = Shortcut.entries - Shortcut.CLOSE_WINDOW - Shortcut.QUIT
        assertEquals(listed.sumOf { it.chords.size }, groups.sumOf { it.items.size })
        val undo = groups.flatMap { it.items }.single { it.label == "Undo" }
        assertEquals('z', undo.baseCharacter)
        assertEquals(KeyEvent.META_CTRL_ON, undo.modifiers)
        val apply = groups.flatMap { it.items }.single { it.label == "Apply crop" }
        assertEquals(KeyEvent.KEYCODE_ENTER, apply.keycode)
    }
}
