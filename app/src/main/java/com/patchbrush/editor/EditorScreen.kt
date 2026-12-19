package com.patchbrush.editor

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowWidthSizeClass
import com.patchbrush.R

@Composable
fun EditorScreen(model: EditorViewModel, onExit: () -> Unit) {
    val ui by model.ui.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) model.open(it) }
    val layout = when (currentWindowAdaptiveInfo().windowSizeClass.windowWidthSizeClass) {
        WindowWidthSizeClass.COMPACT -> EditorLayout.COMPACT
        WindowWidthSizeClass.MEDIUM -> EditorLayout.MEDIUM
        else -> EditorLayout.EXPANDED
    }
    val image = model.canvas.image
    val saveAs = rememberLauncherForActivityResult(CreateDocument((image?.format ?: ImageFormat.PNG).mimeType)) { if (it != null) model.save(it) else model.saveAborted() }
    val saveCopy = {
        try {
            if (image != null) saveAs.launch(image.copyName)
        } catch (_: ActivityNotFoundException) {
            model.saveAborted()
            model.showMessage(R.string.no_save_dialog)
        }
    }
    val save = { if (image?.canReplaceSource == true) model.save() else saveCopy() }
    val actions = EditorActions(
        selectTool = model::selectTool,
        changeSettings = model::changeSettings,
        openImage = {
            try {
                picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            } catch (_: ActivityNotFoundException) {
                model.showMessage(R.string.no_picker)
            }
        },
        undo = model::undo,
        redo = model::redo,
        save = save,
        saveCopy = saveCopy,
        openOffered = model::open,
        saveThenOpen = { model.openAfterSave(it); save() },
        declineOffer = model::declineOffer,
        cancelFill = model::cancelFill,
        applyMask = model::applyMask,
        clearMask = model::clearMask,
        fillSelection = model::fillSelection,
        deselect = model::deselect,
        messageShown = model::messageShown,
        exit = onExit,
    )
    EditorTheme { EditorShell(ui, model.canvas, model, layout, actions) }
}

@Composable
fun EditorTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(), content = content)

private object NoInput : ToolInput {
    override fun down(x: Float, y: Float) = Unit
    override fun move(x: Float, y: Float) = Unit
    override fun up(x: Float, y: Float) = Unit
    override fun cancel() = Unit
}

@Composable
private fun PreviewShell(layout: EditorLayout) =
    EditorTheme { EditorShell(EditorUiState(tool = Tool.BRUSH), CanvasState(), NoInput, layout, EditorActions()) }

@Preview(name = "Compact", widthDp = 400, heightDp = 800)
@Composable
private fun CompactPreview() = PreviewShell(EditorLayout.COMPACT)

@Preview(name = "Medium", widthDp = 700, heightDp = 900)
@Composable
private fun MediumPreview() = PreviewShell(EditorLayout.MEDIUM)

@Preview(name = "Expanded", widthDp = 1280, heightDp = 800)
@Composable
private fun ExpandedPreview() = PreviewShell(EditorLayout.EXPANDED)
