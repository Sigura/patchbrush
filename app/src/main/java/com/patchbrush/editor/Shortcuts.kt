package com.patchbrush.editor

import android.content.res.Resources
import android.view.KeyEvent as AndroidKeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.annotation.StringRes
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.type
import com.patchbrush.R
import core.layer.cropResult

/** When a shortcut applies. Several can hold at once; a key goes to the first one that has something to do. */
enum class KeyContext { FILL, STROKE, CROP, SELECTION, MOVE, BRUSH, PICK, ANY }

private val LETTERS = AndroidKeyEvent.KEYCODE_A..AndroidKeyEvent.KEYCODE_Z

/** `symbol` is what the keys together type, where that says more than their names. */
class Chord(val key: Key, val ctrl: Boolean = false, val shift: Boolean = false, private val symbol: String? = null) {
    private val name = symbol ?: when (key) {
        Key.Escape -> "Esc"
        Key.Enter -> "Enter"
        Key.Delete -> "Delete"
        Key.Backspace -> "Backspace"
        Key.DirectionLeft -> "Left"
        Key.DirectionRight -> "Right"
        Key.DirectionUp -> "Up"
        Key.DirectionDown -> "Down"
        Key.LeftBracket -> "["
        Key.RightBracket -> "]"
        Key.Backslash -> "\\"
        Key.Minus -> "-"
        else -> (if (key.nativeKeyCode in LETTERS) 'A' + (key.nativeKeyCode - LETTERS.first) else '0' + (key.nativeKeyCode - AndroidKeyEvent.KEYCODE_0)).toString()
    }
    private val namesShift = shift && symbol == null

    val text = (if (ctrl) "Ctrl+" else "") + (if (namesShift) "Shift+" else "") + name

    fun matches(e: KeyEvent) = e.key == key && e.isCtrlPressed == ctrl && e.isShiftPressed == shift && !e.isAltPressed && !e.isMetaPressed

    fun info(label: String): KeyboardShortcutInfo {
        val modifiers = (if (ctrl) AndroidKeyEvent.META_CTRL_ON else 0) or (if (namesShift) AndroidKeyEvent.META_SHIFT_ON else 0)
        // The system names only some key codes, but shows every character.
        return if (name.length == 1) KeyboardShortcutInfo(label, name[0].lowercaseChar(), modifiers) else KeyboardShortcutInfo(label, key.nativeKeyCode, modifiers)
    }
}

private fun ctrl(key: Key, shift: Boolean = false, symbol: String? = null) = Chord(key, ctrl = true, shift, symbol)

private fun arrows(shift: Boolean) =
    listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown).map { Chord(it, shift = shift) }

enum class ShortcutGroup(@param:StringRes val label: Int) {
    TOOLS(R.string.shortcuts_tools),
    EDIT(R.string.shortcuts_edit),
    VIEW(R.string.shortcuts_view),
}

/** All shortcut keys. `also` holds keys that work too but are not shown. */
enum class Shortcut(
    val group: ShortcutGroup,
    @param:StringRes val label: Int,
    val context: KeyContext,
    val chords: List<Chord>,
    val also: List<Chord> = emptyList(),
    val repeats: Boolean = false,
    val tool: Tool? = null,
) {
    PAN(Tool.PAN, Key.H),
    BRUSH(Tool.BRUSH, Key.B),
    LINE(Tool.LINE, Key.U),
    ERASER(Tool.ERASER, Key.E),
    WET(Tool.WET, Key.R),
    CLONE(Tool.CLONE, Key.S),
    HEAL(Tool.HEAL, Key.J),
    EYEDROPPER(Tool.EYEDROPPER, Key.I),
    CROP(Tool.CROP, Key.C),
    MOVE(Tool.MOVE, Key.V),
    RECTANGLE(Tool.RECTANGLE, Key.M),
    LASSO(Tool.LASSO, Key.L),
    WAND(Tool.WAND, Key.W),
    SMALLER_BRUSH(ShortcutGroup.TOOLS, R.string.shortcut_smaller_brush, KeyContext.BRUSH, listOf(Chord(Key.LeftBracket)), repeats = true),
    LARGER_BRUSH(ShortcutGroup.TOOLS, R.string.shortcut_larger_brush, KeyContext.BRUSH, listOf(Chord(Key.RightBracket)), repeats = true),

    NEW_WINDOW(ShortcutGroup.EDIT, R.string.open_in_new_window, KeyContext.ANY, listOf(ctrl(Key.N))),
    UNDO(ShortcutGroup.EDIT, R.string.undo, KeyContext.ANY, listOf(ctrl(Key.Z)), repeats = true),
    REDO(ShortcutGroup.EDIT, R.string.redo, KeyContext.ANY, listOf(ctrl(Key.Z, shift = true), ctrl(Key.Y)), repeats = true),
    SAVE(ShortcutGroup.EDIT, R.string.save, KeyContext.ANY, listOf(ctrl(Key.S))),
    SAVE_AS(ShortcutGroup.EDIT, R.string.save_as, KeyContext.ANY, listOf(ctrl(Key.S, shift = true))),
    CUT(ShortcutGroup.EDIT, R.string.cut, KeyContext.ANY, listOf(ctrl(Key.X))),
    COPY(ShortcutGroup.EDIT, R.string.copy, KeyContext.ANY, listOf(ctrl(Key.C))),
    PASTE(ShortcutGroup.EDIT, R.string.paste_as_layer, KeyContext.ANY, listOf(ctrl(Key.V))),
    SELECT_ALL(ShortcutGroup.EDIT, R.string.shortcut_select_all, KeyContext.ANY, listOf(ctrl(Key.A))),
    INVERT_SELECTION(ShortcutGroup.EDIT, R.string.shortcut_invert_selection, KeyContext.ANY, listOf(ctrl(Key.I, shift = true))),
    DESELECT(ShortcutGroup.EDIT, R.string.selection_none, KeyContext.SELECTION, listOf(ctrl(Key.D), Chord(Key.Escape))),
    CLEAR_SELECTION(ShortcutGroup.EDIT, R.string.shortcut_clear_selection, KeyContext.SELECTION, listOf(Chord(Key.Delete), Chord(Key.Backspace))),
    FILL_SELECTION(ShortcutGroup.EDIT, R.string.shortcut_fill_selection, KeyContext.SELECTION, listOf(Chord(Key.Backspace, shift = true))),
    APPLY_CROP(ShortcutGroup.EDIT, R.string.shortcut_apply_crop, KeyContext.CROP, listOf(Chord(Key.Enter)), also = listOf(Chord(Key.NumPadEnter))),
    CANCEL_CROP(ShortcutGroup.EDIT, R.string.shortcut_cancel_crop, KeyContext.CROP, listOf(Chord(Key.Escape))),
    SKIP_COLOR_PICK(ShortcutGroup.EDIT, R.string.shortcut_skip_color_pick, KeyContext.PICK, listOf(Chord(Key.Escape))),
    CANCEL_STROKE(ShortcutGroup.EDIT, R.string.shortcut_cancel_stroke, KeyContext.STROKE, listOf(Chord(Key.Escape))),
    CANCEL_FILL(ShortcutGroup.EDIT, R.string.shortcut_cancel_fill, KeyContext.FILL, listOf(Chord(Key.Escape))),
    NUDGE(ShortcutGroup.EDIT, R.string.shortcut_nudge, KeyContext.MOVE, arrows(shift = false), repeats = true),
    NUDGE_FAR(ShortcutGroup.EDIT, R.string.shortcut_nudge_far, KeyContext.MOVE, arrows(shift = true), repeats = true),

    FIT(ShortcutGroup.VIEW, R.string.shortcut_fit, KeyContext.ANY, listOf(ctrl(Key.Zero))),
    ACTUAL_SIZE(ShortcutGroup.VIEW, R.string.shortcut_actual_size, KeyContext.ANY, listOf(ctrl(Key.One))),
    ZOOM_IN(
        ShortcutGroup.VIEW, R.string.shortcut_zoom_in, KeyContext.ANY, listOf(ctrl(Key.Equals, symbol = "+")),
        also = listOf(ctrl(Key.Equals, shift = true), ctrl(Key.Plus), ctrl(Key.NumPadAdd)), repeats = true,
    ),
    ZOOM_OUT(
        ShortcutGroup.VIEW, R.string.shortcut_zoom_out, KeyContext.ANY, listOf(ctrl(Key.Minus)),
        also = listOf(ctrl(Key.NumPadSubtract)), repeats = true,
    ),
    COMPARE(ShortcutGroup.VIEW, R.string.compare, KeyContext.ANY, listOf(Chord(Key.Backslash))),
    HELP(ShortcutGroup.VIEW, R.string.shortcuts, KeyContext.ANY, listOf(Chord(Key.Slash, shift = true, symbol = "?")));

    constructor(tool: Tool, key: Key) : this(ShortcutGroup.TOOLS, tool.label, KeyContext.ANY, listOf(Chord(key)), tool = tool)

    /** The keys as tooltips and the help show them. */
    val keys: String get() = chords.joinToString { it.text }

    companion object {
        fun of(tool: Tool) = entries.first { it.tool == tool }

        fun available(newWindow: Boolean) = entries.filter { it != NEW_WINDOW || newWindow }
    }
}

/** The table for the system's Keyboard Shortcuts Helper. */
fun shortcutGroups(resources: Resources, newWindow: Boolean): List<KeyboardShortcutGroup> = Shortcut.available(newWindow).groupBy { it.group }.map { (group, shortcuts) ->
    KeyboardShortcutGroup(
        resources.getString(group.label),
        shortcuts.flatMap { s -> s.chords.map { it.info(resources.getString(s.label)) } },
    )
}

/** Does what a key stands for in the current state of the editor. */
class ShortcutKeys(
    private val ui: EditorUiState,
    private val canvas: CanvasState,
    private val input: ToolInput,
    private val actions: EditorActions,
    private val canvasFocused: Boolean,
    private val focusCanvas: () -> Unit,
    private val showHelp: () -> Unit,
) {
    /** False leaves the key to the rest of the screen, so arrows and Enter still work on the controls. */
    fun onKey(event: KeyEvent): Boolean {
        if (event.type == KeyEventType.KeyUp) return released(event.key)
        val matching = Shortcut.entries.filter { s -> (s.chords + s.also).any { it.matches(event) } && (s.context != KeyContext.MOVE || !event.isFromRemote) }
        if (matching.isEmpty()) return false
        val isRepeat = event.nativeKeyEvent.repeatCount > 0
        val done = matching.filter { isActive(it.context) }.sortedBy { it.context }
            .any { isRepeat && !it.repeats || run(it, event.key) }
        // Android turns an Esc that nobody handled into Back, which would close the editor.
        return done || event.key == Key.Escape
    }

    private fun released(key: Key): Boolean {
        when (key) {
            Key.Backslash -> canvas.comparing = false
            Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown -> actions.endNudge()
        }
        return false
    }

    private fun isActive(context: KeyContext): Boolean {
        val nudging = canvas.movedTo != null
        return when (context) {
            KeyContext.FILL -> ui.progress != null
            KeyContext.STROKE -> canvas.touched || nudging
            KeyContext.MOVE -> ui.tool == Tool.MOVE && canvas.image != null && canvasFocused && !canvas.touched
            // Until the pointer or the arrow key is released, other keys must not change what it works on.
            else -> !canvas.touched && !nudging && when (context) {
                KeyContext.CROP -> canvas.crop != null
                KeyContext.SELECTION -> ui.selectionPresent
                KeyContext.BRUSH -> ui.tool.hasBrushSize
                KeyContext.PICK -> ui.pickingColor
                else -> true
            }
        }
    }

    /** False when there was nothing to do, so another context can have the key. */
    private fun run(shortcut: Shortcut, key: Key): Boolean {
        shortcut.tool?.let {
            actions.selectTool(it)
            focusCanvas()
            return true
        }
        when (shortcut) {
            Shortcut.CANCEL_FILL -> actions.cancelFill()
            Shortcut.CANCEL_STROKE -> {
                input.cancel()
                canvas.releasePointer()
            }
            Shortcut.NUDGE -> nudge(key, 1)
            Shortcut.NUDGE_FAR -> nudge(key, 10)
            Shortcut.SMALLER_BRUSH -> actions.changeSettings(ui.settings.resized(larger = false, canvas.image))
            Shortcut.LARGER_BRUSH -> actions.changeSettings(ui.settings.resized(larger = true, canvas.image))
            Shortcut.FIT -> canvas.fit()
            Shortcut.ACTUAL_SIZE -> canvas.zoomBy((1 / canvas.view.scale).toFloat())
            Shortcut.ZOOM_IN -> canvas.zoomBy(ZOOM_STEP)
            Shortcut.ZOOM_OUT -> canvas.zoomBy(1 / ZOOM_STEP)
            Shortcut.COMPARE -> canvas.comparing = canvas.image != null
            Shortcut.HELP -> showHelp()
            Shortcut.NEW_WINDOW -> (actions.openInNewWindow ?: return false)()
            else -> return ui.busy || edit(shortcut)
        }
        return true
    }

    /** What has to wait until the image is not busy, as its button does. */
    private fun edit(shortcut: Shortcut): Boolean {
        when (shortcut) {
            Shortcut.UNDO -> if (ui.canUndo) actions.undo()
            Shortcut.REDO -> if (ui.canRedo) actions.redo()
            Shortcut.SAVE -> if (ui.dirty && !ui.saving) actions.save()
            Shortcut.SAVE_AS -> if (ui.dirty && !ui.saving) actions.saveAs()
            Shortcut.CUT -> actions.cut()
            Shortcut.COPY -> actions.copy()
            Shortcut.PASTE -> actions.pasteLayer()
            Shortcut.SELECT_ALL -> actions.selectAll()
            Shortcut.INVERT_SELECTION -> actions.invertSelection()
            Shortcut.DESELECT -> actions.deselect()
            Shortcut.SKIP_COLOR_PICK -> actions.skipColorPick()
            Shortcut.CLEAR_SELECTION -> actions.clearSelection()
            Shortcut.FILL_SELECTION -> actions.fillSelection()
            Shortcut.APPLY_CROP -> if (canvas.cropChanges(ui.settings.cropSnap)) actions.applyCrop() else return false
            Shortcut.CANCEL_CROP -> {
                val before = canvas.crop
                actions.cancelCrop()
                return canvas.crop != before
            }
            else -> return false
        }
        return true
    }

    private fun nudge(key: Key, step: Int) = when (key) {
        Key.DirectionLeft -> actions.nudgeLayer(-step, 0)
        Key.DirectionRight -> actions.nudgeLayer(step, 0)
        Key.DirectionUp -> actions.nudgeLayer(0, -step)
        else -> actions.nudgeLayer(0, step)
    }
}

internal fun CanvasState.cropChanges(snap: Int): Boolean {
    val document = image?.document ?: return false
    val result = crop?.let { cropResult(it, snap, document.width, document.height) } ?: return false
    return result.w != document.width || result.h != document.height
}
