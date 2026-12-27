package com.patchbrush.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import core.layer.cropResult

/** Does what a key stands for in the current state of the editor. */
class ShortcutKeys(
    private val ui: EditorUiState,
    private val canvas: CanvasState,
    private val input: ToolInput,
    private val actions: EditorActions,
    private val canvasFocused: Boolean,
    private val focusCanvas: () -> Unit,
    /** Runs the action once the user agreed to leave unsaved changes. */
    private val confirmThen: (() -> Unit) -> Unit,
    private val showHelp: () -> Unit,
) {
    /** False leaves the key to the rest of the screen, so arrows and Enter still work on the controls. */
    fun onKey(event: KeyEvent): Boolean {
        if (event.type == KeyEventType.KeyUp) return released(event.key)
        val matching = Shortcut.entries.filter { s -> (s.chords + s.also).any { it.matches(event) } && (s.context != KeyContext.MOVE || !event.isFromRemote) }
        if (matching.isEmpty()) return false
        val isRepeat = event.repeatCount > 0
        val done = matching.filter { isActive(it.context) }.sortedBy { it.context }
            .any { isRepeat && !it.repeats || run(it, event.key) }
        if (done) return true
        if (event.key == Key.Escape && canvas.fullScreen) canvas.fullScreen = false
        // Android turns an Esc that nobody handled into Back, which would close the editor.
        return event.key == Key.Escape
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
            Shortcut.OPEN -> confirmThen(actions.openImage)
            Shortcut.CLOSE_WINDOW -> if (actions.quit != null) confirmThen(actions.exit) else return false
            Shortcut.QUIT -> (actions.quit ?: return false)()
            Shortcut.FULL_SCREEN -> canvas.fullScreen = !canvas.fullScreen && canvas.image != null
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

fun CanvasState.cropChanges(snap: Int): Boolean {
    val document = image?.document ?: return false
    val result = crop?.let { cropResult(it, snap, document.width, document.height) } ?: return false
    return result.w != document.width || result.h != document.height
}
