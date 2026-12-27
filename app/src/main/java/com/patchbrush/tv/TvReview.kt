package com.patchbrush.tv

import android.app.Activity
import android.content.ContentUris
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.patchbrush.editor.EditorActions
import com.patchbrush.editor.EditorUiState
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.MessageBar
import com.patchbrush.editor.Res
import com.patchbrush.editor.UnsavedDialog
import com.patchbrush.editor.review_delete
import com.patchbrush.editor.review_delete_failed
import com.patchbrush.editor.review_done
import com.patchbrush.editor.review_later
import com.patchbrush.editor.review_marked
import com.patchbrush.editor.review_restart
import com.patchbrush.editor.review_result
import com.patchbrush.editor.review_skipped_again
import core.review.Review
import core.review.Verdict
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.launch

/** Android refuses longer lists in one question. */
private const val MOST_PER_REQUEST = 2000

/** Goes through a folder image by image. Files are deleted only from the summary at the end. */
@Composable
fun TvReview(
    model: EditorViewModel, ui: EditorUiState, actions: EditorActions, library: TvLibrary, reviews: ReviewStore, folder: Long,
    safeArea: PaddingValues, onClose: () -> Unit, onInterrupted: () -> Unit,
) {
    val opened by model.opened.collectAsStateWithLifecycle()
    var images by remember { mutableStateOf(emptyMap<Long, TvImage>()) }
    var review by remember { mutableStateOf<Review?>(null) }
    var unsaved by remember { mutableStateOf<Review?>(null) }
    var requested by remember { mutableStateOf<Uri?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(folder) {
        images = library.images(folder).associateBy { ContentUris.parseId(it.uri) }
        review = Review.resume(reviews.load(folder), images.keys.toList())
    }

    fun show(next: Review) {
        review = next
        scope.launch { reviews.save(folder, next) }
    }

    fun step(next: Review) {
        if (next == review) return
        if (model.ui.value.dirty) unsaved = next else show(next)
    }

    val shown = review ?: return
    val uri = shown.current?.let { images.getValue(it).uri }
    LaunchedEffect(uri) {
        requested = uri
        if (uri == null) model.close() else if (model.opened.value != uri) model.open(uri)
    }
    LaunchedEffect(opened) {
        // Another app sent an image.
        val now = model.opened.value
        if (requested != null && now != null && now != requested) onInterrupted()
    }

    if (uri != null) {
        TvViewer(model, ui, actions, library, uri, safeArea, ReviewSteps(shown) { step(it) }, onClose = onClose)
    } else {
        Summary(
            shown, images, ui, actions, library, safeArea, onChange = { show(it) },
            onFailed = { model.showMessage(Res.string.review_delete_failed) },
            onForget = { scope.launch { reviews.save(folder, null); onClose() } },
            onClose = onClose,
        )
    }
    unsaved?.let { next ->
        UnsavedDialog(
            !ui.busy && !ui.saving, onSave = { model.saveThen { step(next) } }, onDiscard = { show(next) }, onClose = { unsaved = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Summary(
    review: Review, images: Map<Long, TvImage>, ui: EditorUiState, actions: EditorActions, library: TvLibrary, safeArea: PaddingValues,
    onChange: (Review) -> Unit, onFailed: () -> Unit, onForget: () -> Unit, onClose: () -> Unit,
) {
    val marked = review.marked
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var asked by remember { mutableStateOf(emptySet<Long>()) }
    var deleting by remember { mutableStateOf(false) }
    val systemDelete = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) onChange(review.without(asked))
    }

    fun delete() {
        if (deleting) return
        val ids = marked.take(MOST_PER_REQUEST)
        val request = library.deleteRequest(ids.map { images.getValue(it).uri })
        if (request != null) {
            asked = ids.toSet()
            return systemDelete.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }
        deleting = true
        scope.launch {
            val gone = marked.filter { library.delete(images.getValue(it).uri) }
            onChange(review.without(gone.toSet()))
            if (gone.size < marked.size) onFailed()
            deleting = false
        }
    }

    BackHandler(onBack = onClose)
    // A tile that disappears takes the focus with it.
    LaunchedEffect(marked) { focus.requestFocus() }
    Box(Modifier.fillMaxSize().testTag("review-summary")) {
        Column {
            Column(Modifier.padding(safeArea).padding(horizontal = 12.dp), Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(Res.string.review_result, review.count(Verdict.KEEP), marked.size, review.count(Verdict.SKIP)),
                    style = MaterialTheme.typography.titleLarge,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // The button that deletes nothing has the focus first.
                    Button(if (marked.isEmpty()) onForget else onClose, Modifier.focusRequester(focus).tvFocus()) {
                        Text(stringResource(if (marked.isEmpty()) Res.string.review_done else Res.string.review_later))
                    }
                    if (marked.isNotEmpty()) {
                        OutlinedButton({ delete() }, Modifier.tvFocus()) { Text(stringResource(Res.string.review_delete, marked.size)) }
                    }
                    if (review.count(Verdict.SKIP) > 0) {
                        OutlinedButton({ onChange(review.repeatSkipped()) }, Modifier.tvFocus()) { Text(stringResource(Res.string.review_skipped_again)) }
                    }
                    OutlinedButton({ onChange(Review(review.ids)) }, Modifier.tvFocus()) { Text(stringResource(Res.string.review_restart)) }
                }
                if (marked.isNotEmpty()) Text(stringResource(Res.string.review_marked), style = MaterialTheme.typography.bodyMedium)
            }
            if (marked.isNotEmpty()) {
                val tiles = marked.map { id -> images.getValue(id).let { Tile(id, it.name, it) { if (!deleting) onChange(review.keep(id)) } } }
                TileGrid(library, listOf(Section(null, tiles)), startAt = null, safeArea, takesFocus = false)
            }
        }
        MessageBar(ui.message, actions, Modifier.align(Alignment.BottomCenter).padding(safeArea))
    }
}
