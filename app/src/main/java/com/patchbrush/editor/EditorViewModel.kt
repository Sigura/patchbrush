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
) : ViewModel(), ToolInput {
    val canvas = CanvasState()

    private val state = MutableStateFlow(
        EditorUiState(tool = Tool.entries.find { it.name == saved.get<String>(KEY_TOOL) } ?: Tool.PAN),
    )
    val ui: StateFlow<EditorUiState> = state.asStateFlow()

    private var openJob: Job? = null
    private var fillJob: Job? = null
    private var selectJob: Job? = null
    private var lastEdit: ImageEdit? = null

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
                canvas.show(load(uri), savedView)
                lastEdit = null
                state.update { it.copy(message = null, canUndo = false, dirty = false, selectionPresent = false) }
            } catch (_: IOException) {
                showMessage(R.string.open_failed)
            } catch (_: SecurityException) {
                showMessage(R.string.open_failed)
            }
        }
    }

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
        val revision = canvas.revision
        val settings = ui.value.settings
        state.update { it.copy(busy = true, progress = 0f, message = null) }
        fillJob = viewModelScope.launch {
            var applied = false
            try {
                val regions = withContext(Dispatchers.Default) { findRegions(image, settings.searchArea.marginFactor) }
                val filled = fill(image, regions, InpaintOptions(settings.patchRadius))
                if (canvas.revision != revision) {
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

    private suspend fun fill(image: EditorImage, regions: List<FillRegion>, options: InpaintOptions): List<FilledRegion> {
        val start = SystemClock.elapsedRealtime()
        val total = regions.sumOf { it.hole.size.toLong() }.toFloat()
        var finished = 0L
        val filled = regions.map { region ->
            val area = region.area
            val rgba = withContext(Dispatchers.Default) { image.bitmap.rgba(area) }
            val before = finished
            val result = inpainter.fill(rgba, area.w, area.h, region.hole, options) { done ->
                state.update { it.copy(progress = (before + done * region.hole.size) / total) }
            }
            finished += region.hole.size
            FilledRegion(region, result)
        }
        val sizes = regions.joinToString { "${it.area.w}x${it.area.h}" }
        Log.i(TAG, "Filled areas of $sizes px in ${SystemClock.elapsedRealtime() - start} ms")
        return filled
    }

    private suspend fun apply(image: EditorImage, filled: List<FilledRegion>) {
        val edit = withContext(Dispatchers.Default) {
            val edit = ImageEdit(image, filled.map { it.region.area }, ui.value.dirty)
            filled.forEach(image.bitmap::write)
            edit
        }
        if (canvas.image !== image) return
        lastEdit = edit
        canvas.pixelsChanged()
        state.update { it.copy(canUndo = true, dirty = true, message = Message(R.string.fill_done, offersUndo = true)) }
    }

    fun undo() {
        val edit = lastEdit ?: return
        if (ui.value.busy) return
        lastEdit = null
        state.update { it.copy(busy = true, canUndo = false, message = null) }
        viewModelScope.launch {
            withContext(Dispatchers.Default) { edit.undo() }
            if (canvas.image === edit.image) {
                canvas.pixelsChanged()
                state.update { it.copy(dirty = edit.wasDirty) }
            }
            state.update { it.copy(busy = false) }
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
