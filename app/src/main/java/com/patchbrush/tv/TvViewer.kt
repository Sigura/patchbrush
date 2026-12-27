package com.patchbrush.tv

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.patchbrush.editor.Chip
import com.patchbrush.editor.CropRatio
import com.patchbrush.editor.EditorActions
import com.patchbrush.editor.EditorCanvas
import com.patchbrush.editor.EditorUiState
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.MessageBar
import com.patchbrush.editor.Res
import com.patchbrush.editor.Tool
import com.patchbrush.editor.UnsavedDialog
import com.patchbrush.editor.cancel
import com.patchbrush.editor.cropChanges
import com.patchbrush.editor.file
import com.patchbrush.editor.filling
import com.patchbrush.editor.isGalleryItem
import com.patchbrush.editor.review_actions
import com.patchbrush.editor.review_back
import com.patchbrush.editor.review_close
import com.patchbrush.editor.review_is_kept
import com.patchbrush.editor.review_is_marked
import com.patchbrush.editor.review_is_skipped
import com.patchbrush.editor.review_keep
import com.patchbrush.editor.review_mark
import com.patchbrush.editor.review_position
import com.patchbrush.editor.review_skip
import com.patchbrush.editor.rotate_left
import com.patchbrush.editor.rotate_right
import com.patchbrush.editor.save
import com.patchbrush.editor.saving
import com.patchbrush.editor.tool_crop
import com.patchbrush.editor.tv_actions
import com.patchbrush.editor.tv_area_hint
import com.patchbrush.editor.tv_compare
import com.patchbrush.editor.tv_crop_hint
import com.patchbrush.editor.tv_delete
import com.patchbrush.editor.tv_delete_failed
import com.patchbrush.editor.tv_delete_text
import com.patchbrush.editor.tv_delete_title
import com.patchbrush.editor.tv_flip
import com.patchbrush.editor.tv_move_down
import com.patchbrush.editor.tv_move_left
import com.patchbrush.editor.tv_move_right
import com.patchbrush.editor.tv_move_up
import com.patchbrush.editor.tv_next
import com.patchbrush.editor.tv_opening
import com.patchbrush.editor.tv_position
import com.patchbrush.editor.tv_previous
import com.patchbrush.editor.tv_remove_area
import com.patchbrush.editor.tv_viewer_hint
import core.document.Turn
import core.layer.moveFrame
import core.layer.scaleFrame
import core.review.Review
import core.review.Verdict
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private enum class Mode { VIEW, ACTIONS, CROP, AREA }

private enum class Action(val icon: ImageVector, val label: StringResource) {
    ROTATE_LEFT(Icons.AutoMirrored.Outlined.RotateLeft, Res.string.rotate_left),
    ROTATE_RIGHT(Icons.AutoMirrored.Outlined.RotateRight, Res.string.rotate_right),
    FLIP(Icons.Outlined.Flip, Res.string.tv_flip),
    CROP(Icons.Outlined.Crop, Res.string.tool_crop),
    REMOVE_AREA(Icons.Outlined.AutoFixHigh, Res.string.tv_remove_area),
    COMPARE(Icons.Outlined.Compare, Res.string.tv_compare),
    SAVE(Icons.Outlined.Save, Res.string.save),
    DELETE(Icons.Outlined.Delete, Res.string.tv_delete),
}

private val OK_KEYS = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Menu)

private val RATIOS = CropRatio.entries.filter { it.ratio != null }

/** The steps of a review and the arrow of each. */
private enum class Step(val key: Key, val label: StringResource) {
    BACK(Key.DirectionLeft, Res.string.review_back),
    DELETE(Key.DirectionUp, Res.string.review_mark),
    SKIP(Key.DirectionDown, Res.string.review_skip),
    KEEP(Key.DirectionRight, Res.string.review_keep),
}

private fun Review.after(step: Step) = when (step) {
    Step.BACK -> back()
    Step.DELETE -> decide(Verdict.DELETE)
    Step.SKIP -> decide(Verdict.SKIP)
    Step.KEEP -> decide(Verdict.KEEP)
}

private val Verdict.label: StringResource
    get() = when (this) {
        Verdict.KEEP -> Res.string.review_is_kept
        Verdict.DELETE -> Res.string.review_is_marked
        Verdict.SKIP -> Res.string.review_is_skipped
    }

/** Makes the arrows decide about the image instead of stepping through the folder. */
class ReviewSteps(val review: Review, val onStep: (Review) -> Unit)

/** How far one press moves the crop frame, as a share of the image. */
private const val CROP_STEP = 0.02

/** How far one press moves the area to remove, as a share of the area. */
private const val AREA_STEP = 0.25

/** How much one repeat of a held key changes a side of the area. */
private const val AREA_GROWTH = 1.05

private val ARROWS = mapOf(Key.DirectionLeft to (-1 to 0), Key.DirectionRight to (1 to 0), Key.DirectionUp to (0 to -1), Key.DirectionDown to (0 to 1))

/** Shows `uri`, steps through its folder or a review of it, and offers the edits that need no pointer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvViewer(
    model: EditorViewModel, ui: EditorUiState, actions: EditorActions, library: TvLibrary, uri: Uri, safeArea: PaddingValues,
    reviewing: ReviewSteps? = null, removesAreas: Boolean = false, onClose: () -> Unit,
) {
    val canvas = model.canvas
    var mode by remember { mutableStateOf(Mode.VIEW) }
    var lastAction by remember { mutableStateOf(Action.ROTATE_LEFT) }
    var images by remember { mutableStateOf(emptyList<TvImage>()) }
    var leaving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Uri?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }

    // The canvas keeps the image before this one until this one is loaded.
    val isLoaded = canvas.image?.file?.uri == uri
    val ready = isLoaded && !ui.busy && !ui.saving
    val index = images.indexOfFirst { it.uri == uri }

    fun removed(gone: Uri) {
        val at = images.indexOfFirst { it.uri == gone }
        images = images.filter { it.uri != gone }
        if (gone != uri) return
        if (images.isEmpty()) onClose() else model.open(images[at.coerceIn(images.indices)].uri)
    }

    var asked by remember { mutableStateOf<Uri?>(null) }
    val systemDelete = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) asked?.let(::removed)
        asked = null
    }

    fun step(by: Int) {
        if (index < 0 || images.size < 2 || index + by < 0) return
        model.offer(images[(index + by) % images.size].uri)
    }

    /** Only for an image that was seen, or that cannot be shown. */
    fun review(step: Step) {
        if (reviewing != null && (ready || !isLoaded && ui.message != null)) reviewing.onStep(reviewing.review.after(step))
    }

    // Pass this on as a lambda: Compose keeps the first `::run`, with the `ui` of that moment.
    fun run(action: Action) {
        lastAction = action
        if (!ready) return
        if (action != Action.COMPARE) canvas.comparing = false
        when (action) {
            Action.ROTATE_LEFT -> actions.turn(Turn.LEFT)
            Action.ROTATE_RIGHT -> actions.turn(Turn.RIGHT)
            Action.FLIP -> actions.turn(Turn.FLIP_HORIZONTAL)
            Action.CROP -> {
                if (ui.settings.cropRatio !in RATIOS) actions.changeSettings(ui.settings.copy(cropRatio = RATIOS[0]))
                actions.selectTool(Tool.CROP)
                mode = Mode.CROP
            }
            Action.REMOVE_AREA -> {
                model.startArea()
                mode = Mode.AREA
            }
            Action.COMPARE -> canvas.comparing = !canvas.comparing
            Action.SAVE -> if (ui.dirty) actions.save()
            Action.DELETE -> if (isGalleryItem(uri)) {
                val request = library.deleteRequest(listOf(uri))
                if (request == null) {
                    deleting = uri
                } else {
                    asked = uri
                    systemDelete.launch(IntentSenderRequest.Builder(request.intentSender).build())
                }
            }
        }
    }

    fun endCrop() {
        actions.selectTool(Tool.PAN)
        mode = Mode.ACTIONS
    }

    BackHandler {
        when {
            mode == Mode.CROP -> endCrop()
            mode == Mode.AREA -> {
                model.cancelArea()
                mode = Mode.ACTIONS
            }
            mode == Mode.ACTIONS -> {
                canvas.comparing = false
                mode = Mode.VIEW
            }
            ui.dirty -> leaving = true
            else -> onClose()
        }
    }
    LaunchedEffect(uri) {
        mode = Mode.VIEW
        canvas.comparing = false
        actions.selectTool(Tool.PAN)
        if (reviewing == null && images.none { it.uri == uri }) images = library.folderOf(uri)
    }
    LaunchedEffect(mode) { if (mode == Mode.VIEW) focus.requestFocus() }

    var okDown by remember { mutableStateOf(false) }
    // A review has chips for its steps, which TalkBack can reach already.
    val browse = if (reviewing != null) emptyList() else listOf(
        CustomAccessibilityAction(stringResource(Res.string.tv_previous)) { step(-1); true },
        CustomAccessibilityAction(stringResource(Res.string.tv_next)) { step(1); true },
    )
    val viewerActions = browse + CustomAccessibilityAction(stringResource(Res.string.tv_actions)) { if (isLoaded) mode = Mode.ACTIONS; isLoaded }
    Column(Modifier.fillMaxSize().padding(if (mode == Mode.VIEW) PaddingValues() else safeArea), Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.weight(1f).fillMaxWidth().testTag("tv-viewer").focusRequester(focus)
                .onKeyEvent { event ->
                    val isDown = event.type == KeyEventType.KeyDown
                    val step = if (reviewing == null) null else Step.entries.find { it.key == event.key }
                    if (step != null) {
                        // One press decides about one image, however long it is.
                        if (isDown && event.nativeKeyEvent.repeatCount == 0) review(step)
                        return@onKeyEvent true
                    }
                    when (event.key) {
                        in OK_KEYS -> {
                            // Opens on the release, which would otherwise press the first button.
                            if (!isDown && okDown && isLoaded) mode = Mode.ACTIONS
                            okDown = isDown
                        }
                        Key.DirectionLeft, Key.DirectionRight -> {
                            // A held key waits for each image, so that decoding does not pile up.
                            val waits = event.nativeKeyEvent.repeatCount > 0 && !isLoaded
                            if (isDown && !waits) step(if (event.key == Key.DirectionLeft) -1 else 1)
                        }
                        else -> return@onKeyEvent false
                    }
                    true
                }
                .focusProperties { canFocus = mode == Mode.VIEW }.focusable()
                .semantics { customActions = viewerActions },
        ) {
            if (isLoaded || ui.message == null) {
                EditorCanvas(
                    canvas, if (mode == Mode.CROP) Tool.CROP else Tool.PAN, ui.settings, ui.busy, oneTap = false, model, onMenu = {},
                    Modifier.focusProperties { canFocus = false },
                )
            }
            if (!isLoaded) {
                Chip(Modifier.align(Alignment.Center)) { Text(stringResource(ui.message?.text ?: Res.string.tv_opening), style = MaterialTheme.typography.titleMedium) }
            }
            if (mode == Mode.VIEW && reviewing != null) {
                // For a finger or a mouse. A remote uses the arrows, so these never take the focus.
                FlowRow(Modifier.align(Alignment.BottomStart).padding(safeArea).focusProperties { canFocus = false }) {
                    val review = reviewing.review
                    Chip { Text(stringResource(Res.string.review_position, review.at + 1, review.ids.size, review.marked.size), style = MaterialTheme.typography.bodyMedium) }
                    review.earlier?.let { Chip { Text(stringResource(it.label), style = MaterialTheme.typography.bodyMedium) } }
                    for (step in Step.entries) StepChip(step.label) { review(step) }
                    StepChip(Res.string.review_actions) { if (isLoaded) mode = Mode.ACTIONS }
                    StepChip(Res.string.review_close) { if (ui.dirty) leaving = true else onClose() }
                }
            } else if (mode == Mode.VIEW) {
                Row(Modifier.align(Alignment.BottomStart).padding(safeArea)) {
                    if (index >= 0) {
                        Chip { Text(stringResource(Res.string.tv_position, index + 1, images.size), style = MaterialTheme.typography.bodyMedium) }
                    }
                    Chip { Text(stringResource(Res.string.tv_viewer_hint), style = MaterialTheme.typography.bodyMedium) }
                }
            }
            if (ui.saving) Chip(Modifier.align(Alignment.TopCenter).padding(safeArea)) { Text(stringResource(Res.string.saving)) }
            if (isLoaded) MessageBar(ui.message, actions, Modifier.align(Alignment.TopCenter).padding(safeArea))
        }
        when (mode) {
            Mode.VIEW -> Unit
            Mode.ACTIONS -> ActionRow(
                Action.entries.filter { (reviewing == null || it != Action.DELETE) && (removesAreas || it != Action.REMOVE_AREA) }, lastAction, { it.isAvailable(ready, ui.dirty, uri) }, { run(it) },
            )
            Mode.AREA -> AreaRow(
                ui.progress,
                onMove = { dx, dy -> model.changeArea { r, w, h -> moveFrame(r, dx * r.w * AREA_STEP, dy * r.h * AREA_STEP, w, h) } },
                onResize = { dx, dy -> model.changeArea { r, w, h -> scaleFrame(r, AREA_GROWTH.pow(dx), AREA_GROWTH.pow(dy), w, h) } },
                onFill = { model.fillArea { mode = Mode.ACTIONS } },
            )
            Mode.CROP -> CropRow(
                ui.settings.cropRatio,
                onRatio = { actions.changeSettings(ui.settings.copy(cropRatio = it)) },
                onMove = { model.slideCrop(it * CROP_STEP) },
                onApply = {
                    if (canvas.cropChanges(ui.settings.cropSnap)) actions.applyCrop()
                    endCrop()
                },
            )
        }
    }

    if (leaving) UnsavedDialog(ready, onSave = actions.save, onDiscard = onClose, onClose = { leaving = false })
    deleting?.let { target ->
        DeleteDialog(images.find { it.uri == target }?.name ?: canvas.image?.source?.name.orEmpty(), onClose = { deleting = null }) {
            scope.launch { if (library.delete(target)) removed(target) else model.showMessage(Res.string.tv_delete_failed) }
        }
    }
}

private fun Action.isAvailable(ready: Boolean, dirty: Boolean, uri: Uri) = ready && when (this) {
    Action.SAVE -> dirty
    Action.DELETE -> isGalleryItem(uri)
    else -> true
}

@Composable
private fun StepChip(label: StringResource, onClick: () -> Unit) =
    Chip(Modifier.focusProperties { canFocus = false }.clickable(onClick = onClick)) { Text(stringResource(label), style = MaterialTheme.typography.bodyMedium) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionRow(shown: List<Action>, first: Action, isAvailable: (Action) -> Boolean, onAction: (Action) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    FlowRow(Modifier.fillMaxWidth().testTag("tv-actions"), Arrangement.SpaceEvenly) {
        for (action in shown) {
            val available = isAvailable(action)
            // A button that cannot be used keeps the focus: every edit makes them all unavailable for a moment.
            Column(
                Modifier.then(if (action == first) Modifier.focusRequester(focus) else Modifier)
                    .tvFocus().clickable { onAction(action) }.semantics { if (!available) disabled() }
                    .alpha(if (available) 1f else 0.4f).width(108.dp).padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(action.icon, contentDescription = null)
                Text(stringResource(action.label), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** The ratio with the focus is the one shown. `onMove` gets -1 for up and 1 for down. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CropRow(selected: CropRatio, onRatio: (CropRatio) -> Unit, onMove: (Int) -> Unit, onApply: () -> Unit) {
    val focus = remember { FocusRequester() }
    val start = remember { if (selected in RATIOS) selected else RATIOS[0] }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth().testTag("tv-crop"), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        FlowRow(
            Modifier.onKeyEvent { event ->
                val by = if (event.key == Key.DirectionUp) -1 else if (event.key == Key.DirectionDown) 1 else return@onKeyEvent false
                if (event.type == KeyEventType.KeyDown) onMove(by)
                true
            },
            Arrangement.spacedBy(16.dp),
        ) {
            for (ratio in RATIOS) {
                Text(
                    ratio.label.orEmpty(),
                    Modifier.then(if (ratio == start) Modifier.focusRequester(focus) else Modifier)
                        .onFocusChanged { if (it.isFocused && ratio != selected) onRatio(ratio) }
                        .tvFocus().clickable(onClick = onApply).padding(horizontal = 20.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        Text(stringResource(Res.string.tv_crop_hint), style = MaterialTheme.typography.bodyMedium)
    }
}

/** A short press of an arrow moves the area, a long one changes its size. */
@Composable
private fun AreaRow(progress: Float?, onMove: (Int, Int) -> Unit, onResize: (Int, Int) -> Unit, onFill: () -> Unit) {
    val focus = remember { FocusRequester() }
    var resized by remember { mutableStateOf(false) }
    var okDown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val remove = stringResource(Res.string.tv_remove_area)
    val moves = listOf(
        Res.string.tv_move_left to Key.DirectionLeft, Res.string.tv_move_right to Key.DirectionRight,
        Res.string.tv_move_up to Key.DirectionUp, Res.string.tv_move_down to Key.DirectionDown,
    ).map { (label, key) ->
        val (x, y) = ARROWS.getValue(key)
        CustomAccessibilityAction(stringResource(label)) { onMove(x, y); true }
    }
    Box(
        Modifier.fillMaxWidth().testTag("tv-area").focusRequester(focus).semantics {
            onClick(remove) { onFill(); true }
            customActions = moves
        }.onKeyEvent { event ->
            val isDown = event.type == KeyEventType.KeyDown
            val arrow = ARROWS[event.key]
            if (arrow == null && event.key !in OK_KEYS) return@onKeyEvent false
            if (arrow == null) {
                if (!isDown && okDown) onFill()
                okDown = isDown
            } else if (!isDown) {
                if (!resized) onMove(arrow.first, arrow.second)
                resized = false
            } else if (event.nativeKeyEvent.repeatCount > 0) {
                resized = true
                onResize(arrow.first, arrow.second)
            }
            true
        }.focusable(),
        Alignment.Center,
    ) {
        Text(
            if (progress == null) stringResource(Res.string.tv_area_hint) else stringResource(Res.string.filling, (progress * 100).roundToInt()),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun DeleteDialog(name: String, onClose: () -> Unit, onDelete: () -> Unit) {
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(Res.string.tv_delete_title)) },
        text = { Text(stringResource(Res.string.tv_delete_text, name)) },
        confirmButton = { TextButton({ onClose(); onDelete() }, Modifier.tvFocus()) { Text(stringResource(Res.string.tv_delete)) } },
        dismissButton = {
            TextButton(onClose, Modifier.focusRequester(focus).tvFocus()) { Text(stringResource(Res.string.cancel)) }
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
    )
}
