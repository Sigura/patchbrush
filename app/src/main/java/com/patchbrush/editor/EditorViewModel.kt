package com.patchbrush.editor

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.patchbrush.R
import core.LRect
import core.Point
import core.document.EditDocument
import core.document.PixelChange
import core.inpaint.FillRegion
import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import core.inpaint.NotEnoughSurroundingsException
import core.inpaint.Stroke
import core.inpaint.maskRegion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class EditorViewModel(
    private val saved: SavedStateHandle,
    private val store: ToolSettingsStore,
    private val inpainter: Inpainter,
    private val load: suspend (Uri) -> EditorImage,
    private val write: suspend (Rendering, Uri) -> Unit,
    private val share: suspend (Rendering) -> Uri,
) : ViewModel(), ToolInput {
    val canvas = CanvasState()

    private val state = MutableStateFlow(
        EditorUiState(tool = Tool.entries.find { it.name == saved.get<String>(KEY_TOOL) } ?: Tool.PAN),
    )
    val ui: StateFlow<EditorUiState> = state.asStateFlow()

    private var openJob: Job? = null
    private var fillJob: Job? = null
    private var selectJob: Job? = null
    private var afterSave: Uri? = null
    private var asNewFile = false

    /** Where the selection drag started. */
    private var anchor = Point(0.0, 0.0)

    init {
        val savedView = saved.get<Bundle>(KEY_VIEW)
        saved.setSavedStateProvider(KEY_VIEW) { if (canvas.image == null && savedView != null) savedView else canvas.saveView() }
        saved.get<Uri>(KEY_URI)?.let { open(it, savedView) }
        viewModelScope.launch {
            val stored = store.load()
            state.update { it.copy(settings = stored) }
            ui.map { it.settings }.distinctUntilChanged().drop(1).collect(store::save)
        }
    }

    fun open(uri: Uri) = open(uri, null)

    private fun open(uri: Uri, savedView: Bundle?) {
        saved[KEY_URI] = uri
        cancelFill()
        openJob?.cancel()
        openJob = viewModelScope.launch {
            try {
                val image = load(uri)
                canvas.show(image, savedView)
                state.update { it.copy(message = null, selectionPresent = false) }
                showHistory(image)
            } catch (_: IOException) {
                showMessage(R.string.open_failed)
            } catch (_: SecurityException) {
                showMessage(R.string.open_failed)
            }
        }
    }

    /** Opens an image that another app sent; asks first when there are unsaved changes. */
    fun offer(uri: Uri) = if (ui.value.dirty) state.update { it.copy(offered = uri) } else open(uri)

    /** Opens `uri` once the next save succeeds. */
    fun openAfterSave(uri: Uri) {
        afterSave = uri
    }

    fun declineOffer() = state.update { it.copy(offered = null) }

    fun showMessage(message: Int) = state.update { it.copy(message = Message(message)) }

    fun messageShown(message: Message) = state.update { if (it.message === message) it.copy(message = null) else it }

    fun selectTool(tool: Tool) {
        saved[KEY_TOOL] = tool.name
        state.update { it.copy(tool = tool) }
    }

    fun changeSettings(settings: ToolSettings) = state.update { it.copy(settings = settings) }

    override fun down(x: Float, y: Float) {
        if (ui.value.busy || canvas.image == null) return
        selectJob?.cancel()
        canvas.dragged = null
        val p = canvas.toImage(x, y)
        when (ui.value.tool) {
            Tool.HEAL -> canvas.stroke = HealStroke(ui.value.settings.diameterInImage(canvas.view.scale)).apply { points.add(p) }
            Tool.RECTANGLE -> {
                anchor = p
                canvas.dragged = LRect(p.x, p.y, 0.0, 0.0)
            }
            else -> Unit
        }
    }

    override fun move(x: Float, y: Float) {
        val p = canvas.toImage(x, y)
        if (canvas.dragged != null) canvas.dragged = rectTo(p)
        val stroke = canvas.stroke ?: return
        val last = stroke.points.last()
        // Closer points would not change the shape, only make the mask slower to draw.
        if (hypot(p.x - last.x, p.y - last.y) >= stroke.diameter / 32) stroke.points.add(p)
    }

    override fun up(x: Float, y: Float) {
        val p = canvas.toImage(x, y)
        if (canvas.dragged != null) select(rectTo(p))
        val stroke = canvas.stroke ?: return
        canvas.stroke = null
        if (ui.value.busy) return
        stroke.points.add(p)
        canvas.mask.add(stroke)
        if (ui.value.settings.autoApply) fillMask(dropOnFailure = stroke)
    }

    override fun cancel() {
        canvas.stroke = null
        canvas.dragged = null
    }

    private fun rectTo(p: Point) = LRect(min(anchor.x, p.x), min(anchor.y, p.y), abs(p.x - anchor.x), abs(p.y - anchor.y))

    /** A tap gives an empty rectangle, which removes the selection. */
    private fun select(r: LRect) {
        val image = canvas.image ?: return
        // Fill must not act on the old selection while the new one is computed.
        setSelection(null)
        selectJob?.cancel()
        selectJob = viewModelScope.launch {
            val selection = withContext(Dispatchers.Default) { image.select(r) }
            if (canvas.image !== image) return@launch
            canvas.dragged = null
            setSelection(selection)
        }
    }

    fun deselect() {
        selectJob?.cancel()
        canvas.dragged = null
        setSelection(null)
    }

    private fun setSelection(selection: Selection?) {
        canvas.selection = selection
        state.update { it.copy(selectionPresent = selection != null) }
    }

    fun clearMask() {
        if (!ui.value.busy) canvas.mask.clear()
    }

    /** Fills everything painted so far as one change. */
    fun applyMask() = fillMask(dropOnFailure = null)

    private fun fillMask(dropOnFailure: HealStroke?) {
        val strokes = canvas.mask.map { Stroke(it.points.toList(), it.diameter) }
        startFill({ image, margin -> image.regionsOf(strokes, margin) }) { applied ->
            if (applied) canvas.mask.clear() else canvas.mask.remove(dropOnFailure)
        }
    }

    fun fillSelection() {
        val selection = canvas.selection ?: return
        startFill({ image, margin -> listOfNotNull(maskRegion(selection.mask, image.bitmap.width, image.bitmap.height, margin)) })
    }

    private fun startFill(findRegions: (EditorImage, Double) -> List<FillRegion>, onEnd: (applied: Boolean) -> Unit = {}) {
        val image = canvas.image ?: return
        if (ui.value.busy) return
        val mark = image.document.historyMark()
        val settings = ui.value.settings
        state.update { it.copy(busy = true, progress = 0f, message = null) }
        fillJob = viewModelScope.launch {
            var applied = false
            try {
                val regions = withContext(Dispatchers.Default) { findRegions(image, settings.searchArea.marginFactor) }
                val filled = fill(image, regions, InpaintOptions(settings.patchRadius))
                if (canvas.image !== image || image.document.historyMark() != mark) {
                    showMessage(R.string.fill_outdated)
                } else {
                    // Once writing starts it has to finish, or a late Cancel would leave half a fill.
                    if (filled.isNotEmpty()) withContext(NonCancellable) { apply(image, filled) }
                    applied = true
                }
            } catch (_: NotEnoughSurroundingsException) {
                showMessage(R.string.fill_no_surroundings)
            } catch (_: OutOfMemoryError) {
                showMessage(R.string.fill_out_of_memory)
            } finally {
                onEnd(applied)
                state.update { it.copy(busy = false, progress = null) }
            }
        }
    }

    private suspend fun fill(image: EditorImage, regions: List<FillRegion>, options: InpaintOptions): List<PixelChange> {
        val start = SystemClock.elapsedRealtime()
        val total = regions.sumOf { it.hole.size.toLong() }.toFloat()
        var finished = 0L
        val filled = regions.map { region ->
            val area = region.area
            val rgba = withContext(Dispatchers.Default) { image.document.active.surface.read(area) }
            val before = finished
            val result = inpainter.fill(rgba, area.w, area.h, region.hole, options) { done ->
                state.update { it.copy(progress = (before + done * region.hole.size) / total) }
            }
            finished += region.hole.size
            PixelChange(area, result)
        }
        val sizes = regions.joinToString { "${it.area.w}x${it.area.h}" }
        Log.i(TAG, "Filled areas of $sizes px in ${SystemClock.elapsedRealtime() - start} ms")
        return filled
    }

    private suspend fun apply(image: EditorImage, filled: List<PixelChange>) {
        withContext(Dispatchers.Default) { image.document.edit(filled) }
        if (canvas.image !== image) return
        canvas.pixelsChanged()
        showHistory(image)
        state.update { it.copy(message = Message(R.string.fill_done, offersUndo = true)) }
    }

    private fun showHistory(image: EditorImage) {
        if (canvas.image !== image) return
        val document = image.document
        state.update { it.copy(canUndo = document.canUndo, canRedo = document.canRedo, dirty = document.historyMark() != image.savedMark) }
    }

    fun undo() = step { it.undo() }

    fun redo() = step { it.redo() }

    private fun step(move: (EditDocument<BitmapSurface>) -> Unit) {
        val image = canvas.image ?: return
        if (ui.value.busy) return
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) { move(image.document) }
                canvas.pixelsChanged()
                showHistory(image)
            } catch (_: OutOfMemoryError) {
                showMessage(R.string.undo_out_of_memory)
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }

    /** Saves over the original when that loses nothing and is allowed, otherwise as a new file. */
    fun requestSave(asNewFile: Boolean = false) {
        val image = canvas.image ?: return
        this.asNewFile = asNewFile
        val step = when {
            image.isUltraHdr && !ui.value.settings.hdrNoticeSeen -> SaveStep.HDR_NOTICE
            asNewFile -> SaveStep.CHOOSE_FILE
            image.isReduced -> SaveStep.REDUCED_SIZE
            image.canReplaceSource -> null
            image.canAskToReplaceSource -> SaveStep.ASK_ACCESS
            else -> SaveStep.CHOOSE_FILE
        }
        state.update { it.copy(saveStep = step) }
        if (step == null) save()
    }

    /** The user agreed to what the current step asked. */
    fun confirmSaveStep() {
        when (ui.value.saveStep) {
            SaveStep.HDR_NOTICE -> {
                changeSettings(ui.value.settings.copy(hdrNoticeSeen = true))
                requestSave(asNewFile)
            }
            SaveStep.REDUCED_SIZE -> requestSave(asNewFile = true)
            else -> Unit
        }
    }

    fun accessGranted() {
        canvas.image?.source?.writable = true
        requestSave()
    }

    /** The system dialog of the current step is on the screen, or could not be shown. */
    fun saveStepShown() = state.update { it.copy(saveStep = null) }

    fun cancelSave() {
        afterSave = null
        saveStepShown()
    }

    /** Writes the image to `target`, or over the file it came from. Editing goes on meanwhile. */
    fun save(target: Uri? = null) {
        val image = canvas.image ?: return
        val uri = target ?: image.source?.uri ?: return
        export(image, R.string.save_failed, onDenied = { if (target == null) requestSave(asNewFile = true) else afterSave = null }) { rendering, mark ->
            write(rendering, uri)
            image.savedMark = mark
            showHistory(image)
            state.update { it.copy(savedTo = uri, message = Message(R.string.saved)) }
            // Edits made during the save are not in the file, so this can ask again.
            afterSave?.let(::offer)
            afterSave = null
        }
    }

    fun share() {
        val image = canvas.image ?: return
        export(image, R.string.share_failed) { rendering, _ ->
            val uri = share(rendering)
            state.update { it.copy(shared = uri) }
        }
    }

    fun shareShown() = state.update { it.copy(shared = null) }

    private fun export(image: EditorImage, failed: Int, onDenied: () -> Unit = {}, use: suspend (Rendering, Int) -> Unit) {
        if (ui.value.busy || ui.value.saving) return
        state.update { it.copy(busy = true, saving = true, message = null) }
        viewModelScope.launch {
            var denied = false
            try {
                val mark = image.document.historyMark()
                val quality = ui.value.settings.quality
                val rendering = try {
                    withContext(Dispatchers.Default) { image.render(quality) }
                } finally {
                    state.update { it.copy(busy = false) }
                }
                use(rendering, mark)
            } catch (_: IOException) {
                afterSave = null
                showMessage(failed)
            } catch (_: SecurityException) {
                denied = true
                showMessage(failed)
            } catch (_: OutOfMemoryError) {
                afterSave = null
                showMessage(R.string.save_out_of_memory)
            } finally {
                state.update { it.copy(saving = false) }
            }
            if (denied) onDenied()
        }
    }

    fun cancelFill() {
        fillJob?.cancel()
    }

    private companion object {
        const val TAG = "Patchbrush"
        const val KEY_TOOL = "tool"
        const val KEY_URI = "uri"
        const val KEY_VIEW = "view"
    }
}
