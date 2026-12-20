package com.patchbrush.tv

import android.net.Uri
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.patchbrush.editor.EditorActions
import com.patchbrush.editor.EditorUiState
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.SaveStepDialog
import com.patchbrush.editor.UnsavedDialog

/** The edge of the picture that a TV may cut off. */
private const val OVERSCAN = 0.05f

/** Everything the app offers on a TV without a pointer: choose an image, look at it, and simple edits. */
@Composable
fun TvScreen(model: EditorViewModel, ui: EditorUiState, actions: EditorActions, library: TvLibrary) {
    val opened by model.opened.collectAsStateWithLifecycle()
    var folder by rememberSaveable { mutableStateOf<Long?>(null) }
    var lastViewed by rememberSaveable { mutableStateOf<Uri?>(null) }
    LaunchedEffect(Unit) {
        // Left over from the normal editor, when its mouse was unplugged.
        model.deselect()
        model.clearMask()
    }
    MaterialTheme(darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints {
                val safeArea = PaddingValues(maxWidth * OVERSCAN, maxHeight * OVERSCAN)
                val uri = opened
                if (uri == null) {
                    TvStart(library, folder, lastViewed, safeArea, onFolder = { folder = it }, onOpen = model::open)
                } else {
                    TvViewer(model, ui, actions, library, uri, safeArea) {
                        lastViewed = uri
                        model.close()
                    }
                }
            }
        }
        SaveStepDialog(ui.saveStep, model.canvas.image, actions)
        ui.offered?.let {
            UnsavedDialog(!ui.busy && !ui.saving, { actions.saveThenOpen(it) }, { actions.openOffered(it) }, actions.declineOffer)
        }
    }
}
