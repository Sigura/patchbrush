package com.patchbrush.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import org.jetbrains.compose.resources.StringResource

/** When a shortcut applies. Several can hold at once; a key goes to the first one that has something to do. */
enum class KeyContext { FILL, STROKE, CROP, SELECTION, MOVE, BRUSH, PICK, ANY }

private val LETTERS = listOf(
    Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M,
    Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
)

private val DIGITS = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

/** `symbol` is what the keys together type, where that says more than their names. */
class Chord(val key: Key, val ctrl: Boolean = false, val shift: Boolean = false, private val symbol: String? = null) {
    val name = symbol ?: when (key) {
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
        Key.F11 -> "F11"
        in LETTERS -> ('A' + LETTERS.indexOf(key)).toString()
        else -> ('0' + DIGITS.indexOf(key)).toString()
    }
    val namesShift = shift && symbol == null

    val text = (if (ctrl) "Ctrl+" else "") + (if (namesShift) "Shift+" else "") + name

    fun matches(e: KeyEvent) = e.key == key && e.isCtrlPressed == ctrl && e.isShiftPressed == shift && !e.isAltPressed && !e.isMetaPressed
}

private fun ctrl(key: Key, shift: Boolean = false, symbol: String? = null) = Chord(key, ctrl = true, shift, symbol)

private fun arrows(shift: Boolean) =
    listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown).map { Chord(it, shift = shift) }

enum class ShortcutGroup(val label: StringResource) {
    TOOLS(Res.string.shortcuts_tools),
    EDIT(Res.string.shortcuts_edit),
    VIEW(Res.string.shortcuts_view),
}

/** All shortcut keys. `also` holds keys that work too but are not shown. */
enum class Shortcut(
    val group: ShortcutGroup,
    val label: StringResource,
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
    SMALLER_BRUSH(ShortcutGroup.TOOLS, Res.string.shortcut_smaller_brush, KeyContext.BRUSH, listOf(Chord(Key.LeftBracket)), repeats = true),
    LARGER_BRUSH(ShortcutGroup.TOOLS, Res.string.shortcut_larger_brush, KeyContext.BRUSH, listOf(Chord(Key.RightBracket)), repeats = true),

    OPEN(ShortcutGroup.EDIT, Res.string.open_image, KeyContext.ANY, listOf(ctrl(Key.O))),
    NEW_WINDOW(ShortcutGroup.EDIT, Res.string.open_in_new_window, KeyContext.ANY, listOf(ctrl(Key.N))),
    CLOSE_WINDOW(ShortcutGroup.EDIT, Res.string.shortcut_close_window, KeyContext.ANY, listOf(ctrl(Key.W))),
    QUIT(ShortcutGroup.EDIT, Res.string.shortcut_quit, KeyContext.ANY, listOf(ctrl(Key.Q))),
    UNDO(ShortcutGroup.EDIT, Res.string.undo, KeyContext.ANY, listOf(ctrl(Key.Z)), repeats = true),
    REDO(ShortcutGroup.EDIT, Res.string.redo, KeyContext.ANY, listOf(ctrl(Key.Z, shift = true), ctrl(Key.Y)), repeats = true),
    SAVE(ShortcutGroup.EDIT, Res.string.save, KeyContext.ANY, listOf(ctrl(Key.S))),
    SAVE_AS(ShortcutGroup.EDIT, Res.string.save_as, KeyContext.ANY, listOf(ctrl(Key.S, shift = true))),
    CUT(ShortcutGroup.EDIT, Res.string.cut, KeyContext.ANY, listOf(ctrl(Key.X))),
    COPY(ShortcutGroup.EDIT, Res.string.copy, KeyContext.ANY, listOf(ctrl(Key.C))),
    PASTE(ShortcutGroup.EDIT, Res.string.paste_as_layer, KeyContext.ANY, listOf(ctrl(Key.V))),
    SELECT_ALL(ShortcutGroup.EDIT, Res.string.shortcut_select_all, KeyContext.ANY, listOf(ctrl(Key.A))),
    INVERT_SELECTION(ShortcutGroup.EDIT, Res.string.shortcut_invert_selection, KeyContext.ANY, listOf(ctrl(Key.I, shift = true))),
    DESELECT(ShortcutGroup.EDIT, Res.string.selection_none, KeyContext.SELECTION, listOf(ctrl(Key.D), Chord(Key.Escape))),
    CLEAR_SELECTION(ShortcutGroup.EDIT, Res.string.shortcut_clear_selection, KeyContext.SELECTION, listOf(Chord(Key.Delete), Chord(Key.Backspace))),
    FILL_SELECTION(ShortcutGroup.EDIT, Res.string.shortcut_fill_selection, KeyContext.SELECTION, listOf(Chord(Key.Backspace, shift = true))),
    APPLY_CROP(ShortcutGroup.EDIT, Res.string.shortcut_apply_crop, KeyContext.CROP, listOf(Chord(Key.Enter)), also = listOf(Chord(Key.NumPadEnter))),
    CANCEL_CROP(ShortcutGroup.EDIT, Res.string.shortcut_cancel_crop, KeyContext.CROP, listOf(Chord(Key.Escape))),
    SKIP_COLOR_PICK(ShortcutGroup.EDIT, Res.string.shortcut_skip_color_pick, KeyContext.PICK, listOf(Chord(Key.Escape))),
    CANCEL_STROKE(ShortcutGroup.EDIT, Res.string.shortcut_cancel_stroke, KeyContext.STROKE, listOf(Chord(Key.Escape))),
    CANCEL_FILL(ShortcutGroup.EDIT, Res.string.shortcut_cancel_fill, KeyContext.FILL, listOf(Chord(Key.Escape))),
    NUDGE(ShortcutGroup.EDIT, Res.string.shortcut_nudge, KeyContext.MOVE, arrows(shift = false), repeats = true),
    NUDGE_FAR(ShortcutGroup.EDIT, Res.string.shortcut_nudge_far, KeyContext.MOVE, arrows(shift = true), repeats = true),

    FIT(ShortcutGroup.VIEW, Res.string.shortcut_fit, KeyContext.ANY, listOf(ctrl(Key.Zero))),
    ACTUAL_SIZE(ShortcutGroup.VIEW, Res.string.shortcut_actual_size, KeyContext.ANY, listOf(ctrl(Key.One), Chord(Key.One))),
    ZOOM_IN(
        ShortcutGroup.VIEW, Res.string.shortcut_zoom_in, KeyContext.ANY, listOf(ctrl(Key.Equals, symbol = "+"), Chord(Key.Equals, symbol = "+")),
        also = listOf(ctrl(Key.Equals, shift = true), ctrl(Key.Plus), ctrl(Key.NumPadAdd), Chord(Key.Equals, shift = true), Chord(Key.Plus), Chord(Key.NumPadAdd)),
        repeats = true,
    ),
    ZOOM_OUT(
        ShortcutGroup.VIEW, Res.string.shortcut_zoom_out, KeyContext.ANY, listOf(ctrl(Key.Minus), Chord(Key.Minus)),
        also = listOf(ctrl(Key.NumPadSubtract), Chord(Key.NumPadSubtract)), repeats = true,
    ),
    FULL_SCREEN(ShortcutGroup.VIEW, Res.string.full_screen, KeyContext.ANY, listOf(Chord(Key.F11))),
    COMPARE(ShortcutGroup.VIEW, Res.string.compare, KeyContext.ANY, listOf(Chord(Key.Backslash))),
    HELP(ShortcutGroup.VIEW, Res.string.shortcuts, KeyContext.ANY, listOf(Chord(Key.Slash, shift = true, symbol = "?")));

    constructor(tool: Tool, key: Key) : this(ShortcutGroup.TOOLS, tool.label, KeyContext.ANY, listOf(Chord(key)), tool = tool)

    /** The keys as tooltips and the help show them. */
    val keys: String get() = chords.joinToString { it.text }

    companion object {
        fun of(tool: Tool) = entries.first { it.tool == tool }

        /** `windows`: the app closes its own windows and quits, as on the desktop. */
        fun available(newWindow: Boolean, windows: Boolean = false) =
            entries.filter { (it != NEW_WINDOW || newWindow) && (it != CLOSE_WINDOW && it != QUIT || windows) }
    }
}

