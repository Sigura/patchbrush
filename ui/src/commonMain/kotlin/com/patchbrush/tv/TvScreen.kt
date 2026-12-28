package com.patchbrush.tv

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.patchbrush.editor.EditorActions
import com.patchbrush.editor.EditorUiState
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.PlatformUri
import com.patchbrush.editor.SaveStepDialog
import com.patchbrush.editor.UnsavedDialog

/** The edge of the picture that a TV may cut off. */
private const val OVERSCAN = 0.05f

/**
 * Everything the app offers on a TV without a pointer: choose an image, look at it, simple edits, and the review of a folder.
 * With `onLeave` it is the folder browser of the normal editor, which shows the chosen image itself.
 */
@Composable
fun TvScreen(
    model: EditorViewModel, ui: EditorUiState, actions: EditorActions, library: TvLibrary, reviews: ReviewStore, platform: TvPlatform,
    removesAreas: Boolean = false, onLeave: (() -> Unit)? = null,
) {
    val opened by model.opened.collectAsState()
    var folder by rememberSaveable { mutableStateOf<Long?>(null) }
    var lastViewed by rememberSaveable { mutableStateOf<PlatformUri?>(null) }
    var reviewing by rememberSaveable { mutableStateOf<Long?>(null) }
    val before = remember(reviewing) { model.opened.value }
    LaunchedEffect(opened, reviewing) {
        // Another app sent an image.
        val now = model.opened.value
        if (reviewing == null && now != null && now != before) onLeave?.invoke()
    }
    LaunchedEffect(Unit) {
        if (onLeave != null) return@LaunchedEffect
        // Left over from the normal editor, when its mouse was unplugged.
        model.deselect()
        model.clearMask()
    }
    MaterialTheme(darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                val safeArea = PaddingValues(maxWidth * OVERSCAN, maxHeight * OVERSCAN)
                val uri = opened
                val inReview = reviewing
                if (inReview != null) {
                    TvReview(
                        model, ui, actions, library, reviews, platform.systemDelete, inReview, safeArea,
                        onClose = {
                            model.close()
                            reviewing = null
                        },
                        onInterrupted = {
                            reviewing = null
                            onLeave?.invoke()
                        },
                    )
                } else if (uri == null || onLeave != null) {
                    TvStart(
                        library, reviews, platform, folder, lastViewed, safeArea, onFolder = { folder = it },
                        onOpen = {
                            model.open(it)
                            onLeave?.invoke()
                        },
                        onReview = { reviewing = it }, onLeave,
                    )
                } else {
                    TvViewer(model, ui, actions, library, platform.systemDelete, uri, safeArea, removesAreas = removesAreas) {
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
