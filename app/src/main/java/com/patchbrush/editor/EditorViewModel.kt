package com.patchbrush.editor

import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.patchbrush.R
import core.Point
import core.inpaint.Inpainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import kotlin.math.hypot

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
            val message = try {
                canvas.show(load(uri), savedView)
                null
            } catch (_: IOException) {
                R.string.open_failed
            } catch (_: SecurityException) {
                R.string.open_failed
            }
            state.update { it.copy(message = message) }
        }
    }

    fun showMessage(message: Int) = state.update { it.copy(message = message) }

    fun selectTool(tool: Tool) {
        saved[KEY_TOOL] = tool.name
        state.update { it.copy(tool = tool) }
    }

    fun changeSettings(settings: ToolSettings) = state.update { it.copy(settings = settings) }

    override fun down(x: Float, y: Float) {
        if (ui.value.tool != Tool.HEAL || ui.value.busy || canvas.image == null) return
        val diameter = ui.value.settings.diameterInImage(canvas.view.scale)
        canvas.stroke = HealStroke(diameter).apply { points.add(canvas.toImage(x, y)) }
    }

    override fun move(x: Float, y: Float) {
        val stroke = activeStroke() ?: return
        val p = canvas.toImage(x, y)
        val last = stroke.points.last()
        // Closer points would not change the shape, only make the mask slower to draw.
        if (hypot(p.x - last.x, p.y - last.y) >= stroke.diameter / 32) stroke.points.add(p)
    }

    override fun up(x: Float, y: Float) {
        val stroke = activeStroke() ?: return
        stroke.points.add(canvas.toImage(x, y))
        val image = canvas.image ?: return
        state.update { it.copy(busy = true, progress = 0f) }
        fillJob = viewModelScope.launch {
            try {
                val points = stroke.points.toList()
                val request = withContext(Dispatchers.Default) { healRequest(image, points, stroke.diameter) }
                if (request != null) {
                    inpainter.fill(request.rgba, request.area.w, request.area.h, request.hole) { done ->
                        state.update { it.copy(progress = done) }
                    }
                }
            } finally {
                if (canvas.stroke === stroke) canvas.stroke = null
                state.update { it.copy(busy = false) }
            }
        }
    }

    override fun cancel() {
        if (activeStroke() != null) canvas.stroke = null
    }

    /** The stroke being painted; null while a finished one is filled. */
    private fun activeStroke(): HealStroke? = if (ui.value.busy) null else canvas.stroke

    fun cancelFill() {
        fillJob?.cancel()
    }

    private companion object {
        const val KEY_TOOL = "tool"
        const val KEY_URI = "uri"
        const val KEY_VIEW = "view"
    }
}
