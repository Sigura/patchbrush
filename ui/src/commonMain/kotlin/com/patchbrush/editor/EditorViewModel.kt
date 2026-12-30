package com.patchbrush.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import core.IntRect
import core.LRect
import core.Point
import core.brush.BrushStroke
import core.brush.Clip
import core.brush.CloneStroke
import core.brush.DabPoint
import core.brush.PaintStroke
import core.brush.RestoreStroke
import core.brush.Tip
import core.brush.WetStroke
import core.document.EditDocument
import core.document.PixelChange
import core.document.PixelSurface
import core.document.Turn
import core.document.clearedPixels
import core.document.cropMask
import core.document.layerPixels
import core.document.visiblePixels
import core.inpaint.FillRegion
import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import core.inpaint.NotEnoughSurroundingsException
import core.inpaint.Stroke
import core.inpaint.blendFill
import core.inpaint.joinedHoles
import core.inpaint.maskRegion
import core.inpaint.neuralRegion
import core.layer.Corner
import core.layer.cropResult
import core.layer.fitRatio
import core.layer.handleAt
import core.layer.middleFrame
import core.layer.moveFrame
import core.layer.pastedPlace
import core.layer.resizeByCorner
import core.layer.resizeFrame
import core.layer.slideFrame
import core.mask.MaskOp
import core.mask.combineMasks
import core.mask.invertMask
import org.jetbrains.compose.resources.StringResource
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorViewModel(
    private val saved: WindowMemory,
    private val store: SettingsStore,
    private val inpainter: Inpainter,
    private val load: suspend (PlatformUri) -> EditorImage,
    private val write: suspend (Rendering, PlatformUri) -> Unit,
    private val share: suspend (Rendering) -> PlatformUri,
    private val toClipboard: suspend (Rendering) -> Unit,
    private val recoveries: UnsavedWorkStore,
    val errors: ErrorLog,
    /** Fills with [FillEngine.NEURAL]; null where the app has no model. */
    private val neural: Inpainter? = null,
) : ViewModel(), ToolInput {
    val canvas = CanvasState()

    private val state = MutableStateFlow(
        EditorUiState(tool = Tool.entries.find { it.name == saved.tool } ?: Tool.HEAL, neuralFill = neural != null),
    )
    val ui: StateFlow<EditorUiState> = state.asStateFlow()

    /** The file that is open, being opened or could not be opened. */
    val opened: StateFlow<PlatformUri?> = saved.opened

    /** The package of the app that sent the open image. */
    val sender: String? get() = opened.value?.let { saved.sender(it) }

    fun sentBy(image: PlatformUri, sender: String?) {
        saved.setSender(image, sender)
    }

    private var openJob: Job? = null

    /** Of the image that is open. */
    private var recovery: UnsavedWork? = null
    private var fillJob: Job? = null
    private var patchRepeats = 0
    private var selectJob: Job? = null
    private var areaJob: Job? = null
    private val selecting = SupervisorJob(viewModelScope.coroutineContext[Job])
    private var afterSave: (() -> Unit)? = null
    private var asNewFile = false

    /** Follows the finger with the crop frame or the layer it has grabbed. */
    private var dragged: ((Point) -> Unit)? = null
    private var cropBefore: LRect? = null

    /** Where the arrow keys moved the layer, while that is being made a step. */
    private var nudged: LRect? = null

    /** Remembers where the clone stamp was, for a stroke that is taken back. */
    private class Painting(val tool: Tool, val samples: Channel<Sample>, val job: Job, val cloneSource: Point?, val cloneOffset: Point?) {
        var pressure = 1f
    }

    /** A point of a stroke, and when the event with it happened. */
    private class Sample(val point: DabPoint, val inputTime: Long)

    /** Where the tool was last, on the screen, and its pressure. */
    private var lastMove = Triple(0f, 0f, 1f)

    /** The stroke under the finger. */
    private var painting: Painting? = null

    /** The finger that is down picks a colour when it is lifted. */
    private var picksOnUp = false

    /** Where the colour under the pointer is to be read next, and the job that reads it. */
    private var sampleAt: Point? = null
    private var sampling: Job? = null

    /** A drag of the Line tool, which paints when it is released. */
    private class LineDrag(val pressure: Float, val eraser: Boolean)
    private var lineDrag: LineDrag? = null

    /** Where the last stroke of a painting tool ended, for a straight line to the next Shift + click. */
    private var strokeEnd: Pair<EditorImage, Point>? = null

    /** A press with Shift: a click draws a line, a drag sets the brush size. */
    private class ShiftPress(val x: Float, val y: Float, val pressure: Float, val eraser: Boolean, val size: Float) {
        var sizing = false
    }
    private var shiftPress: ShiftPress? = null

    /** The newest stroke; it can still be drawing after the finger is lifted. Every other edit waits for it. */
    private var strokeJob: Job? = null

    /** From where the clone stamp paints to where it copies from, in image pixels. */
    private var cloneOffset: Point? = null

    /** Takes back the clone source that the pointer has set, until it is released. */
    private var restoreSource: (() -> Unit)? = null

    /** The selection shape under the finger, and what it will do to the selection. */
    private var drawn: SelectionShape? = null
    private var dragOp = MaskOp.REPLACE

    /** Where the selection drag started. */
    private var anchor = Point(0.0, 0.0)

    init {
        val savedView = saved.keptView
        saved.keepView { if (canvas.image == null && savedView != null) savedView else canvas.viewState() }
        saved.opened.value?.let { open(it, savedView) }
        viewModelScope.launch {
            var synced = store.load()
            state.update { it.copy(settings = synced, pickingColor = it.pickingColor && synced.pickOnSelect) }
            settingsLoaded = true
            offerGestureHint()
            // Both flows only tell that something changed, here or in another window. Reading the store again
            // after that keeps a late echo of an own save from taking back a newer change.
            merge(ui.map { it.settings }.distinctUntilChanged(), store.settings).conflate().collect {
                val own = ui.value.settings
                if (own != synced) {
                    synced = own
                    store.save(own)
                } else {
                    val stored = store.load()
                    if (ui.value.settings == own) {
                        // The frame on screen belongs to the ratio it was drawn with.
                        synced = if (canvas.crop == null) stored else stored.copy(cropRatio = own.cropRatio)
                        state.update { it.copy(settings = synced) }
                    }
                }
            }
        }
    }

    fun open(uri: PlatformUri) = open(uri, null)

    private fun open(uri: PlatformUri, savedView: ViewState?) {
        saved.setOpened(uri)
        cancelFill()
        cancel()
        openJob?.cancel()
        state.update { it.copy(message = null) }
        openJob = viewModelScope.launch {
            try {
                val image = load(uri)
                val new = recoveries.open(uri)
                val restored = try {
                    new.attach(image)
                } catch (e: Throwable) {
                    new.close()
                    throw e
                }
                recovery?.discard()
                recovery = new
                canvas.show(image, savedView)
                cloneOffset = null
                resetCrop()
                state.update {
                    val message = if (restored) Message(Res.string.restored, MessageAction.DISCARD) else null
                    it.copy(message = message, selectionPresent = false, pickingColor = it.picksFirst(it.tool))
                }
                offerGestureHint()
                showHistory(image)
            } catch (e: FileNotFoundException) {
                recoveries.forget(uri)
                showMessage(Res.string.open_failed, e)
            } catch (e: IOException) {
                showMessage(Res.string.open_failed, e)
            } catch (e: SecurityException) {
                showMessage(Res.string.open_failed, e)
            } catch (e: OutOfMemoryError) {
                showMessage(Res.string.open_out_of_memory, e)
            }
        }
    }

    /** Opens the file again as it is, without the unsaved changes that were brought back. */
    fun discardRestored() = opened.value?.let(::open) ?: Unit

    /** The user leaves without the unsaved changes. */
    fun discardChanges() {
        recovery?.discard()
        recovery = null
    }

    /** Android or the user has closed the window, perhaps without a chance to save. */
    override fun onCleared() {
        if (ui.value.dirty) recovery?.close() else recovery?.discard()
    }

    /** Drops the image and its unsaved changes. */
    fun close() {
        discardChanges()
        saved.setOpened(null)
        afterSave = null
        cancelFill()
        cancel()
        openJob?.cancel()
        canvas.close()
        state.update { it.copy(message = null, selectionPresent = false, canUndo = false, canRedo = false, dirty = false) }
    }

    /** `release` gives up the access to the file. */
    fun openDropped(uri: PlatformUri, release: () -> Unit) {
        open(uri)
        openJob?.invokeOnCompletion { release() }
    }

    /** Opens an image that another app sent; asks first when there are unsaved changes. */
    fun offer(uri: PlatformUri) = if (ui.value.dirty) state.update { it.copy(offered = uri) } else open(uri)

    /** Opens `uri` once the next save succeeds. */
    fun openAfterSave(uri: PlatformUri) {
        afterSave = { offer(uri) }
    }

    /** Runs `action` once the image is saved, and not at all when it is not. */
    fun saveThen(action: () -> Unit) {
        afterSave = action
        requestSave()
    }

    fun declineOffer() = state.update { it.copy(offered = null) }

    fun showMessage(message: StringResource, action: MessageAction? = null) = state.update { it.copy(message = Message(message, action)) }

    private fun showMessage(message: StringResource, cause: Throwable) {
        logWarning("An action failed and shows a message", cause)
        val uri = opened.value
        // While another image opens, the canvas still shows the previous one.
        val name = canvas.image?.source?.takeIf { it.uri == uri }?.name ?: uri?.fileName
        errors.add(message, name.orEmpty(), cause)
        state.update { it.copy(message = Message(message, MessageAction.DETAILS)) }
    }

    fun messageShown(message: Message) = state.update { if (it.message === message) it.copy(message = null) else it }

    fun selectTool(tool: Tool) {
        saved.tool = tool.name
        // Choosing Clone, even again, makes the next tap set its source.
        state.update { it.copy(tool = tool, pickingColor = it.picksFirst(tool), settingCloneSource = tool == Tool.CLONE) }
        resetCrop()
    }

    private fun EditorUiState.picksFirst(tool: Tool) = settings.pickOnSelect && tool.picksColorFirst

    fun setCompact(on: Boolean) {
        state.update { it.copy(compact = on) }
        offerGestureHint()
    }

    private var settingsLoaded = false

    /** Once, on a phone, when an image is open and no other message is showing. */
    private fun offerGestureHint() {
        val ui = ui.value
        if (!settingsLoaded || !ui.compact || ui.settings.gestureHintSeen || canvas.image == null || ui.message != null) return
        changeSettings(ui.settings.copy(gestureHintSeen = true))
        state.update { it.copy(message = Message(Res.string.gesture_hint, MessageAction.GESTURES)) }
    }

    /** The next tap on the image picks the colour. */
    fun startColorPick() = state.update { it.copy(pickingColor = true) }

    fun skipColorPick() = state.update { it.copy(pickingColor = false) }

    fun changeSettings(settings: ToolSettings) {
        val ratio = ui.value.settings.cropRatio
        state.update {
            val switchedOff = it.settings.pickOnSelect && !settings.pickOnSelect
            val picking = it.pickingColor && settings.color == it.settings.color && !switchedOff
            it.copy(settings = settings, pickingColor = picking)
        }
        if (settings.cropRatio != ratio) resetCrop()
    }

    /** The largest frame of the chosen ratio. */
    fun resetCrop() {
        val document = canvas.image?.document
        canvas.crop = if (document == null || ui.value.tool != Tool.CROP) null else {
            fitRatio(LRect(0.0, 0.0, document.width.toDouble(), document.height.toDouble()), cropRatio(document))
        }
    }

    private fun cropRatio(document: EditDocument<*>) = ui.value.settings.cropRatio.of(document.width, document.height)

    /** Moves the crop frame by a share of the image, along the axis where it has room. */
    fun slideCrop(share: Double) {
        val document = canvas.image?.document ?: return
        canvas.crop = slideFrame(canvas.crop ?: return, share, document.width.toDouble(), document.height.toDouble())
    }

    fun applyCrop() {
        val document = canvas.image?.document ?: return
        val area = cropResult(canvas.crop ?: return, ui.value.settings.cropSnap, document.width, document.height) ?: return
        step { it.crop(area) }
    }

    fun turn(turn: Turn) {
        step { it.turn(turn) }
    }

    fun setActiveLayer(index: Int) = step { it.setActive(index) }

    fun setLayerVisible(index: Int, visible: Boolean) = step { it.setVisible(index, visible) }

    fun moveLayer(from: Int, to: Int) = step { it.moveLayer(from, to) }

    fun mergeLayerDown(index: Int) = step { it.mergeDown(index) }

    fun removeLayer(index: Int) = step { it.removeLayer(index) }

    /**
     * Adds the image as a layer, made smaller when it is larger than the document. It goes around
     * `at`, in image coordinates, or in the middle. `release` gives up the access to the file.
     */
    fun pasteLayer(uri: PlatformUri, at: Point? = null, release: () -> Unit = {}) {
        val image = canvas.image
        if (image == null || ui.value.busy) return release()
        val failed = if (at == null) Res.string.paste_failed else Res.string.drop_failed
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                strokeJob?.join()
                val pasted = load(uri)
                withContext(Dispatchers.Default) {
                    val document = image.document
                    val surface = image.surfaceOf(pasted.document.active.surface).also { it.reduce() }
                    val k = document.width.toDouble() / image.width
                    val place = pastedPlace(surface.width, surface.height, document.width, document.height, at?.let { Point(it.x * k, it.y * k) })
                    document.addLayer(pasted.source?.name.orEmpty(), surface, place)
                }
                documentChanged(image)
            } catch (e: IOException) {
                showMessage(failed, e)
            } catch (e: SecurityException) {
                showMessage(failed, e)
            } catch (e: OutOfMemoryError) {
                showMessage(Res.string.undo_out_of_memory, e)
            } finally {
                state.update { it.copy(busy = false) }
            }
        }.invokeOnCompletion { release() }
    }

    /** Copies what is selected of the active layer, or all of it when nothing is selected. */
    fun copy() {
        viewModelScope.launch {
            copying { image ->
                toClipboard(renderCopy(image, image.document.activeIndex, canvas.selection?.mask) ?: return@copying)
                // Newer versions show the copy themselves.
                if (!systemShowsCopies) showMessage(Res.string.copied)
            }
        }
    }

    /** Like [copy], and then removes it. The only layer stays and becomes transparent. */
    fun cut() {
        viewModelScope.launch {
            copying { image ->
                val document = image.document
                val mask = canvas.selection?.mask
                toClipboard(renderCopy(image, document.activeIndex, mask) ?: return@copying)
                withContext(Dispatchers.Default) {
                    when {
                        mask != null -> document.edit { clearedPixels(it, mask, document.width) }
                        document.layers.size > 1 -> document.removeLayer(document.activeIndex)
                        else -> document.clearActive()
                    }
                    document.layers.forEach { it.surface.reduce() }
                }
                documentChanged(image)
            }
        }
    }

    /** The file of a layer, for other apps. Null when there is none; a message then tells why. */
    suspend fun exportLayer(index: Int): PlatformUri? {
        var uri: PlatformUri? = null
        copying { image -> uri = renderCopy(image, index, mask = null)?.let { share(it) } }
        return uri
    }

    /** Keeps other edits away while `action` reads the pixels. */
    private suspend fun copying(action: suspend (EditorImage) -> Unit) {
        val image = canvas.image ?: return
        if (ui.value.busy) return
        state.update { it.copy(busy = true, message = null) }
        try {
            strokeJob?.join()
            selecting.children.forEach { it.join() }
            if (canvas.image === image) action(image)
        } catch (e: IOException) {
            showMessage(Res.string.copy_failed, e)
        } catch (e: OutOfMemoryError) {
            showMessage(Res.string.undo_out_of_memory, e)
        } finally {
            state.update { it.copy(busy = false) }
        }
    }

    /** Null when there is nothing to copy or too much; a message then tells which. */
    private suspend fun renderCopy(image: EditorImage, index: Int, mask: ByteArray?): Rendering? {
        val document = image.document
        val area = withContext(Dispatchers.Default) { document.copyArea(index, mask) }
        if (area == null || !image.limits.bitmap.allows(area.w, area.h)) {
            showMessage(if (area == null) Res.string.copy_empty else Res.string.copy_too_large)
            return null
        }
        val copy = withContext(Dispatchers.Default) { document.copyLayer(index, area, mask) }
        val name = document.layers[index].name.ifEmpty { image.source?.name ?: "image" }.substringBeforeLast('.')
        return Rendering(copy, "$name.png", ImageFormat.PNG, quality = 100, source = null)
    }

    private fun documentChanged(image: EditorImage) {
        if (canvas.image !== image) return
        canvas.pixelsChanged()
        if (canvas.selection == null) state.update { it.copy(selectionPresent = false) }
        if (canvas.crop == null) resetCrop()
        if (canvas.cloneSource == null) cloneOffset = null
        showHistory(image)
    }

    override fun down(x: Float, y: Float, keys: HeldKeys, pressure: Float, eraser: Boolean) {
        lastMove = Triple(x, y, pressure)
        if (ui.value.busy || canvas.image == null) return
        if (ui.value.pickingColor) {
            picksOnUp = true
            sample(canvas.toImage(x, y))
            return
        }
        if (keys.shift && ui.value.tool.hasBrushSize) {
            shiftPress = ShiftPress(x, y, pressure, eraser, ui.value.settings.sizeIn(canvas.image))
            return
        }
        dragOp = if (keys.shift) MaskOp.ADD else if (keys.alt) MaskOp.SUBTRACT else ui.value.selectionMode
        val p = canvas.toImage(x, y)
        val cloneLine = ui.value.tool == Tool.CLONE && ui.value.settings.cloneLine && canvas.cloneSource != null &&
            !keys.alt && !ui.value.settingCloneSource
        if (ui.value.tool == Tool.LINE || cloneLine) {
            if (!cloneLine && (keys.alt || keys.ctrl)) return pickColor(p)
            lineDrag = LineDrag(pressure, eraser)
            canvas.line = p to p
            return
        }
        if (ui.value.tool.paints) return startStroke(p, keys, pressure, if (eraser) Tool.ERASER else ui.value.tool)
        when (ui.value.tool) {
            Tool.HEAL -> ui.value.settings.let { s ->
                canvas.stroke = HealStroke(s.diameterInImage(canvas.view.scale, canvas.density, canvas.image), s.pressureMask, if (s.showMask) startLayer() else null)
                    .apply { add(p, pressure.toDouble()) }.also(::showMask)
            }
            Tool.RECTANGLE -> {
                anchor = p
                drawn = RectangleShape(LRect(p.x, p.y, 0.0, 0.0))
            }
            Tool.LASSO -> drawn = LassoShape().apply { points.add(p) }
            Tool.CROP -> grabCrop(p)
            Tool.MOVE -> grabLayer(p, keepAspect = !keys.shift)
            Tool.WAND -> drawn = WandShape(p, ui.value.settings.tolerance)
            Tool.EYEDROPPER -> sample(p)
            else -> Unit
        }
        if (drawn != null) canvas.dragged = drawn
    }

    /** For a pen that is pressed harder in place: Compose passes on no event whose position did not change. */
    fun press(pressure: Float) {
        val (x, y, before) = lastMove
        if (pressure != before && (painting != null || canvas.stroke != null)) move(x, y, pressure)
    }

    override fun move(x: Float, y: Float, pressure: Float) {
        lastMove = Triple(x, y, pressure)
        shiftPress?.let { return resizeBrush(it, x, y) }
        val p = canvas.toImage(x, y)
        canvas.line?.let { canvas.line = it.first to p }
        if (picksOnUp || ui.value.tool == Tool.EYEDROPPER) sample(p)
        paint(p, pressure)
        dragged?.invoke(p)
        when (val shape = drawn) {
            is RectangleShape -> {
                drawn = RectangleShape(rectTo(p))
                canvas.dragged = drawn
            }
            is LassoShape -> if (p != shape.points.last()) shape.points.add(p)
            else -> Unit
        }
        val stroke = canvas.stroke ?: return
        val last = stroke.points.last()
        // Closer points would not change the shape, only make the mask slower to draw.
        if (hypot(p.x - last.x, p.y - last.y) >= stroke.diameter / 32) stroke.add(p, pressure.toDouble()) else stroke.widen(pressure.toDouble())
        showMask(stroke)
    }

    override fun up(x: Float, y: Float) {
        shiftPress?.let { press ->
            shiftPress = null
            canvas.sizingAt = null
            if (press.sizing) return
            lineTo(press, x, y)
        }
        val p = canvas.toImage(x, y)
        endSample()
        lineDrag?.let { drag ->
            val from = canvas.line?.first ?: p
            lineDrag = null
            canvas.line = null
            if (!ui.value.busy) startStroke(from, HeldKeys(), drag.pressure, if (drag.eraser) Tool.ERASER else ui.value.tool)
        }
        if (painting != null) canvas.image?.let { strokeEnd = it to p }
        // A pen that is being lifted reports hardly any pressure.
        painting?.let { paint(p, it.pressure) }
        painting?.samples?.close()
        painting = null
        restoreSource = null
        dragged?.invoke(p)
        dragged = null
        canvas.movedTo?.let { place -> step(after = { canvas.movedTo = null }) { it.setPlace(it.activeIndex, place) } }
        if ((ui.value.tool == Tool.EYEDROPPER || picksOnUp) && !ui.value.busy) pickColor(p)
        picksOnUp = false
        when (val shape = drawn) {
            // A tap gives an empty rectangle, which removes the selection or leaves it as it is.
            is RectangleShape -> select(RectangleShape(rectTo(p)))
            null -> Unit
            else -> select(shape)
        }
        drawn = null
        val stroke = canvas.stroke ?: return
        canvas.stroke = null
        if (ui.value.busy) return stroke.layer?.end() ?: Unit
        stroke.add(p, stroke.shares?.last() ?: 1.0)
        canvas.mask.add(stroke)
        stroke.layer?.end()
        if (ui.value.settings.autoApply) fillMask(dropOnFailure = stroke)
    }

    override fun cancel() {
        picksOnUp = false
        endSample()
        lineDrag = null
        canvas.line = null
        shiftPress = null
        canvas.sizingAt = null
        painting?.let {
            it.job.cancel()
            canvas.cloneSource = it.cloneSource
            cloneOffset = it.cloneOffset
        }
        painting = null
        restoreSource?.invoke()
        restoreSource = null
        if (dragged != null) canvas.crop = cropBefore
        dragged = null
        canvas.movedTo = null
        val stroke = canvas.stroke
        canvas.stroke = null
        stroke?.layer?.end()
        drawn = null
        canvas.dragged = null
    }

    private fun EditorImage.toDocument(p: Point) = (document.width.toDouble() / width).let { Point(p.x * it, p.y * it) }

    /** How far from its middle a handle can be hit, in document pixels. */
    private fun handleReach(image: EditorImage) = canvas.handleReach / canvas.view.scale * image.document.width / image.width

    private fun grabCrop(at: Point) {
        val image = canvas.image ?: return
        val start = canvas.crop ?: return
        val from = image.toDocument(at)
        val w = image.document.width.toDouble()
        val h = image.document.height.toDouble()
        val handle = handleAt(start, from, handleReach(image))
        val isInside = from.x in start.x..start.x + start.w && from.y in start.y..start.y + start.h
        if (handle == null && !isInside) return
        cropBefore = start
        val grip = handle?.on(start) ?: from
        dragged = { p ->
            val to = image.toDocument(p)
            val dx = to.x - from.x
            val dy = to.y - from.y
            canvas.crop = if (handle == null) {
                moveFrame(start, dx, dy, w, h)
            } else {
                resizeFrame(start, handle, grip.x + dx, grip.y + dy, cropRatio(image.document), w, h)
            }
        }
    }

    private fun grabLayer(at: Point, keepAspect: Boolean) {
        val image = canvas.image ?: return
        val start = image.document.active.place
        val from = image.toDocument(at)
        val reach = handleReach(image)
        val corner = Corner.entries.map { it to it.on(start) }
            .filter { (_, c) -> abs(c.x - from.x) <= reach && abs(c.y - from.y) <= reach }
            .minByOrNull { (_, c) -> hypot(c.x - from.x, c.y - from.y) }
        cropBefore = canvas.crop
        dragged = { p ->
            val to = image.toDocument(p)
            val dx = to.x - from.x
            val dy = to.y - from.y
            val place = if (corner == null) {
                start.copy(x = start.x + dx.roundToInt(), y = start.y + dy.roundToInt())
            } else {
                resizeByCorner(start, corner.first, corner.second.x + dx, corner.second.y + dy, keepAspect)
            }
            if (image.document.allows(place)) canvas.movedTo = place
        }
    }

    /** Moves the active layer on the screen. [endNudge] makes one step of all moves since the last one. */
    fun nudgeLayer(dx: Int, dy: Int) {
        val image = canvas.image ?: return
        if (ui.value.busy && nudged == null) return
        val from = canvas.movedTo ?: image.document.active.place
        val place = from.copy(x = from.x + dx, y = from.y + dy)
        if (image.document.allows(place)) canvas.movedTo = place
    }

    fun endNudge() {
        // A drag makes its own step when the pointer is released.
        if (canvas.movedTo == null || dragged != null) return
        viewModelScope.launch {
            // The step before this one can still be running.
            ui.first { !it.busy }
            val place = canvas.movedTo ?: return@launch
            if (dragged != null) return@launch
            nudged = place
            step(after = {
                nudged = null
                // Keys pressed meanwhile have moved it on.
                if (canvas.movedTo == place) canvas.movedTo = null
            }) { it.setPlace(it.activeIndex, place) }
        }
    }

    override fun longPress(x: Float, y: Float): Boolean {
        if (painting == null) return false
        cancel()
        pickColor(canvas.toImage(x, y))
        return true
    }

    override fun fingerTap(fingers: Int) {
        when (fingers) {
            2 -> undo()
            3 -> redo()
            4 -> canvas.fullScreen = !canvas.fullScreen
        }
    }

    fun setCloneSource(on: Boolean) = state.update { it.copy(settingCloneSource = on) }

    /** The next stroke copies from where the source was set, as the first stroke after setting it did. */
    fun resetCloneSource() {
        val set = canvas.cloneSet ?: return
        if (painting != null) return
        canvas.cloneSource = set
        cloneOffset = null
    }

    private fun pickColor(p: Point) {
        val image = canvas.image ?: return
        viewModelScope.launch {
            strokeJob?.join()
            val color = withContext(Dispatchers.Default) { image.colorAt(p, ui.value.settings.sampleSize) }
            if (color == null) return@launch
            changeSettings(ui.value.settings.withColor(color))
            state.update { it.copy(pickingColor = false) }
        }
    }

    /** Shows the colour under the pointer while one is picked. Reads one point at a time, always the newest. */
    private fun sample(p: Point) {
        val image = canvas.image ?: return
        sampleAt = p
        if (sampling?.isActive == true) return
        sampling = viewModelScope.launch {
            strokeJob?.join()
            while (true) {
                val at = sampleAt ?: break
                sampleAt = null
                canvas.sampled = withContext(Dispatchers.Default) { image.colorAt(at, ui.value.settings.sampleSize) }
            }
        }
    }

    private fun endSample() {
        sampling?.cancel()
        sampling = null
        sampleAt = null
        canvas.sampled = null
    }

    private fun resizeBrush(press: ShiftPress, x: Float, y: Float) {
        val dx = x - press.x
        if (!press.sizing && hypot(dx, y - press.y) < SHIFT_DRAG_SLOP * canvas.density) return
        press.sizing = true
        canvas.sizingAt = Offset(press.x, press.y)
        val settings = ui.value.settings
        // The outline grows by as much as the pointer moved to the right.
        val perPixel = if (settings.sizeMode == SizeMode.SCREEN) 1f / canvas.density else (1 / canvas.view.scale).toFloat()
        changeSettings(settings.withSize((press.size + dx * perPixel).roundToInt().toFloat().coerceIn(settings.sizes(canvas.image))))
    }

    /** Starts the stroke of a Shift + click: from the end of the last stroke when there is one, else where it was clicked. */
    private fun lineTo(press: ShiftPress, x: Float, y: Float) {
        val image = canvas.image ?: return
        val tool = if (press.eraser) Tool.ERASER else ui.value.tool
        val from = strokeEnd?.takeIf { it.first === image }?.second
        if (!tool.paints || from == null) return down(x, y, HeldKeys(), press.pressure, press.eraser)
        startStroke(from, HeldKeys(), press.pressure, tool)
        paint(canvas.toImage(x, y), press.pressure)
    }

    private fun startStroke(p: Point, keys: HeldKeys, pressure: Float, tool: Tool) {
        val image = canvas.image ?: return
        val sourceBefore = canvas.cloneSource
        val offsetBefore = cloneOffset
        if (tool == Tool.CLONE) {
            if (keys.alt || ui.value.settingCloneSource) {
                val wasSetting = ui.value.settingCloneSource
                val setBefore = canvas.cloneSet
                restoreSource = {
                    canvas.cloneSource = sourceBefore
                    canvas.cloneSet = setBefore
                    cloneOffset = offsetBefore
                    setCloneSource(wasSetting)
                }
                canvas.cloneSource = p
                canvas.cloneSet = p
                cloneOffset = null
                return setCloneSource(false)
            }
            val source = canvas.cloneSource ?: return showMessage(Res.string.clone_needs_source)
            // The first stroke after setting the source fixes the distance for all that follow.
            if (cloneOffset == null) cloneOffset = Point(source.x - p.x, source.y - p.y)
        } else if ((keys.alt || keys.ctrl) && tool.usesColor) {
            return pickColor(p)
        }
        val k = image.document.width.toDouble() / image.width
        val offset = cloneOffset?.let { Point(it.x * k, it.y * k) } ?: Point(0.0, 0.0)
        val diameter = ui.value.settings.diameterInImage(canvas.view.scale, canvas.density, image) * k
        val selection = canvas.selection
        val settings = ui.value.settings
        val samples = Channel<Sample>(Channel.UNLIMITED)
        val before = strokeJob
        val layer = startLayer()
        val job = viewModelScope.launch {
            before?.join()
            runStroke(image, samples, k, layer) { surface -> newStroke(image.document, surface, tool, settings, diameter, offset, selection) }
        }
        job.invokeOnCompletion { layer?.end() }
        strokeJob = job
        painting = Painting(tool, samples, job, sourceBefore, offsetBefore)
        paint(p, pressure)
    }

    private fun paint(p: Point, pressure: Float) {
        val running = painting ?: return
        running.pressure = pressure
        running.samples.trySend(Sample(DabPoint(p.x, p.y, pressure.toDouble()), canvas.inputTime))
        cloneOffset?.let { if (running.tool == Tool.CLONE) canvas.cloneSource = Point(p.x + it.x, p.y + it.y) }
    }

    /** Only for a pen: the loupe of a finger has to follow the stroke, and the window draws it. */
    private fun startLayer() = if (canvas.penDown) canvas.layer?.start() else null

    private fun showMask(stroke: HealStroke) {
        val layer = stroke.layer
        if (layer?.isShown != true) return canvas.timing?.onWindow(canvas.inputTime) ?: Unit
        layer.mask(stroke, PAINTING.toArgb(), canvas.inputTime)
        layer.show()
    }

    /** Draws points as they arrive, all waiting ones at once. `k` is the number of document pixels per image pixel. */
    private suspend fun runStroke(
        image: EditorImage, samples: Channel<Sample>, k: Double, layer: PenStroke?, create: (ImageSurface) -> PaintStroke<*>,
    ) {
        val document = image.document
        var stroke: PaintStroke<*>? = null
        var recorded = false
        try {
            val surface = withContext(Dispatchers.Default) { document.startStroke().also { it.reduce() } }
            stroke = create(surface)
            val box = document.active.box
            val layers = document.layers
            for (first in samples) {
                val new = generateSequence(first) { samples.tryReceive().getOrNull() }.toList()
                val waiting = new.map { it.point }.map { DabPoint(it.x * k - box.x, it.y * k - box.y, it.pressure) }
                val inputTime = new.last().inputTime
                val changed = withContext(Dispatchers.Default) {
                    stroke.draw(waiting)?.also { layer?.paint(layers, it.copy(x = it.x + box.x, y = it.y + box.y), inputTime) }
                }
                if (changed == null || canvas.image !== image) continue
                if (layer?.isShown == true) {
                    layer.show()
                } else {
                    canvas.pixelsChanged()
                    canvas.timing?.onWindow(inputTime)
                }
            }
            val last = withContext(Dispatchers.Default) { stroke.finish() }
            if ((last != null || layer != null) && canvas.image === image) canvas.pixelsChanged()
            val replaced = stroke.replaced()
            withContext(NonCancellable + Dispatchers.Default) {
                if (replaced.isNotEmpty()) document.recordStroke(surface, replaced) else document.cancelStroke()
                recorded = true
            }
            showHistory(image)
        } catch (e: CancellationException) {
            // A cancel that comes after the last step of the stroke is too late.
            if (recorded) {
                showHistory(image)
            } else {
                withContext(NonCancellable + Dispatchers.Default) {
                    stroke?.revert()
                    document.cancelStroke()
                }
            }
            canvas.pixelsChanged()
            throw e
        } catch (e: OutOfMemoryError) {
            withContext(Dispatchers.Default) {
                stroke?.revert()
                document.cancelStroke()
            }
            canvas.pixelsChanged()
            showMessage(Res.string.undo_out_of_memory, e)
        }
    }

    private fun newStroke(
        document: EditDocument<ImageSurface>,
        surface: ImageSurface,
        tool: Tool,
        s: ToolSettings,
        diameter: Double,
        offset: Point,
        selection: Selection?,
    ): PaintStroke<*> {
        val tip = Tip(
            diameter, s.hardness.toDouble(), s.spacing.toDouble(), s.flow.toDouble(), s.opacity.toDouble(), s.pressureSize, s.pressureFlow,
            s.tipShape,
        )
        val layer = document.active
        val layers = document.layers
        val clip = selection?.let { Clip(it.mask, document.width, -layer.box.x, -layer.box.y) }
        return when (tool) {
            Tool.ERASER -> document.originalUnderActive()?.let { RestoreStroke(surface, tip, clip, it) } ?: BrushStroke(surface, tip, clip, color = null)
            Tool.WET -> WetStroke(surface, tip, clip, surface.components(s.color), s.wetness.toDouble(), s.mix.toDouble())
            Tool.CLONE -> {
                val merged = { untouched: PixelSurface, area: IntRect -> visiblePixels(layers, layer, untouched, area) }
                CloneStroke(surface, tip, clip, offset.x.roundToInt(), offset.y.roundToInt(), if (s.cloneMerged) merged else null)
            }
            else -> BrushStroke(surface, tip, clip, surface.components(s.color))
        }
    }

    private fun rectTo(p: Point) = LRect(min(anchor.x, p.x), min(anchor.y, p.y), abs(p.x - anchor.x), abs(p.y - anchor.y))

    fun setSelectionMode(mode: MaskOp) = state.update { it.copy(selectionMode = mode) }

    private fun select(shape: SelectionShape) {
        val op = dragOp
        canvas.dragged = shape
        changeSelection(keepsOld = op != MaskOp.REPLACE) { image, old -> combineMasks(old?.mask, shape.mask(image), op) }
    }

    fun selectAll() = changeSelection(keepsOld = false) { image, _ -> ByteArray(image.document.width * image.document.height) { 1 } }

    fun invertSelection() = changeSelection(keepsOld = true) { image, old ->
        invertMask(old?.mask ?: ByteArray(image.document.width * image.document.height))
    }

    private fun changeSelection(keepsOld: Boolean, change: (EditorImage, Selection?) -> ByteArray) {
        val image = canvas.image ?: return
        val shape = canvas.dragged
        val running = selectJob
        if (!keepsOld) {
            selecting.cancelChildren()
            canvas.selection = null
        }
        // Fill must not act on the old selection while the new one is computed.
        state.update { it.copy(selectionPresent = false) }
        // Started only once selectJob is set: the job can end before launch returns, and it compares itself with selectJob.
        val job = viewModelScope.launch(selecting, CoroutineStart.LAZY) {
            // What an unfinished change selects is the base of this one.
            if (keepsOld) running?.join()
            strokeJob?.join()
            val old = canvas.selection
            try {
                val selection = withContext(Dispatchers.Default) { image.selection(change(image, old)) }
                if (canvas.image === image) setSelection(selection, ready = selectJob === coroutineContext[Job])
            } catch (e: OutOfMemoryError) {
                showMessage(Res.string.undo_out_of_memory, e)
                if (canvas.image === image) setSelection(old, ready = selectJob === coroutineContext[Job])
            } finally {
                if (canvas.dragged === shape) canvas.dragged = null
            }
        }
        selectJob = job
        job.start()
    }

    fun deselect() {
        selecting.cancelChildren()
        canvas.dragged = null
        setSelection(null)
    }

    /** `ready` is false while later changes to the selection are still being computed. */
    private fun setSelection(selection: Selection?, ready: Boolean = true) {
        canvas.selection = selection
        state.update { it.copy(selectionPresent = selection != null && ready) }
    }

    /** Makes the selected pixels of the active layer transparent. */
    fun clearSelection() {
        val selection = canvas.selection ?: return
        step { document -> document.edit { clearedPixels(it, selection.mask, document.width) } }
    }

    fun clearMask() {
        if (!ui.value.busy) canvas.mask.clear()
    }

    /** Fills everything painted so far as one change. */
    fun applyMask() = fillMask(dropOnFailure = null)

    private fun fillMask(dropOnFailure: HealStroke?) {
        val strokes = canvas.mask.map { Stroke(it.points.toList(), it.diameter, it.shares?.toList()) }
        startFill({ image, box, margin -> image.regionsOf(strokes, box, margin) }, strength = ui.value.settings.healStrength.toDouble()) { applied ->
            if (applied) {
                canvas.mask.clear()
                canvas.lastPatch = strokes
                patchRepeats = 0
            } else {
                canvas.mask.remove(dropOnFailure)
            }
        }
    }

    /** Fills the place of the last Heal fill again. Another seed, because the same one would give the same pixels. */
    fun repeatPatch() {
        val strokes = canvas.lastPatch ?: return
        startFill({ image, box, margin -> image.regionsOf(strokes, box, margin) }, InpaintOptions().seed + patchRepeats + 1, ui.value.settings.healStrength.toDouble()) { applied ->
            if (applied) patchRepeats++
        }
    }

    fun fillSelection() {
        val selection = canvas.selection ?: return
        if (!ui.value.selectionPresent) return
        val regions = { image: EditorImage, box: IntRect, margin: Double ->
            listOfNotNull(maskRegion(cropMask(selection.mask, image.document.width, box), box.w, box.h, margin))
        }
        startFill(regions, InpaintOptions().seed + selection.fills) { applied -> if (applied) selection.fills++ }
    }

    /** Shows a rectangle that [changeArea] changes and [fillArea] fills. */
    fun startArea() {
        val image = canvas.image ?: return
        canvas.dragged = RectangleShape(middleFrame(image.width.toDouble(), image.height.toDouble()))
    }

    fun changeArea(change: (LRect, w: Double, h: Double) -> LRect) {
        val image = canvas.image ?: return
        val area = canvas.dragged as? RectangleShape ?: return
        canvas.dragged = RectangleShape(change(area.rect, image.width.toDouble(), image.height.toDouble()))
    }

    /** Calls `onFilled` after a fill. After a failed one, the area is still there. */
    fun fillArea(onFilled: () -> Unit) {
        val area = canvas.dragged as? RectangleShape ?: return
        if (ui.value.busy) return
        changeSelection(keepsOld = false) { image, _ -> area.mask(image) }
        areaJob = viewModelScope.launch {
            selectJob?.join()
            val selection = canvas.selection
            fillSelection()
            fillJob?.join()
            deselect()
            if (selection != null && selection.fills > 0) onFilled() else canvas.dragged = area
        }
    }

    fun cancelArea() {
        areaJob?.cancel()
        cancelFill()
        deselect()
    }

    private fun startFill(
        findRegions: (EditorImage, IntRect, Double) -> List<FillRegion>, seed: Int = InpaintOptions().seed, strength: Double = 1.0, onEnd: (applied: Boolean) -> Unit,
    ) {
        val image = canvas.image ?: return
        if (ui.value.busy) return
        val settings = ui.value.settings
        state.update { it.copy(busy = true, progress = 0f, message = null) }
        fillJob = viewModelScope.launch {
            var applied = false
            try {
                strokeJob?.join()
                val mark = image.document.historyMark()
                val box = image.document.active.box
                val engine = neural?.takeIf { settings.fillEngine == FillEngine.NEURAL }
                val regions = withContext(Dispatchers.Default) {
                    val found = findRegions(image, box, settings.searchArea.marginFactor)
                    // The squares of the model around several holes could overlap, and the last one would undo the fills under it.
                    if (engine == null) found else listOfNotNull(neuralRegion(joinedHoles(found, box.w, box.h), box.w, box.h))
                }
                val filled = fill(image, regions, engine ?: inpainter, InpaintOptions(settings.patchRadius, seed), strength)
                if (canvas.image !== image || image.document.historyMark() != mark) {
                    showMessage(Res.string.fill_outdated)
                } else {
                    // Once writing starts it has to finish, or a late Cancel would leave half a fill.
                    if (filled.isNotEmpty()) withContext(NonCancellable) { apply(image, filled) }
                    applied = true
                }
            } catch (_: NotEnoughSurroundingsException) {
                showMessage(Res.string.fill_no_surroundings)
            } catch (e: OutOfMemoryError) {
                showMessage(Res.string.fill_out_of_memory, e)
            } catch (e: FillModelException) {
                showMessage(Res.string.fill_model_failed, e)
            } finally {
                onEnd(applied)
                state.update { it.copy(busy = false, progress = null) }
            }
        }
    }

    private suspend fun fill(image: EditorImage, regions: List<FillRegion>, inpainter: Inpainter, options: InpaintOptions, strength: Double): List<PixelChange> {
        val start = elapsedMillis()
        val total = regions.sumOf { it.hole.size.toLong() }.toFloat()
        var finished = 0L
        val filled = regions.map { region ->
            val area = region.area
            val rgba = withContext(Dispatchers.Default) { layerPixels(image.document.active, area) }
            val before = finished
            val result = inpainter.fill(rgba, area.w, area.h, region.hole, options) { done ->
                state.update { it.copy(progress = (before + done * region.hole.size) / total) }
            }
            finished += region.hole.size
            PixelChange(area, withContext(Dispatchers.Default) { blendFill(rgba, result, region.hole, strength) })
        }
        val sizes = regions.joinToString { "${it.area.w}x${it.area.h}" }
        logInfo("Filled areas of $sizes px in ${elapsedMillis() - start} ms")
        return filled
    }

    private suspend fun apply(image: EditorImage, filled: List<PixelChange>) {
        withContext(Dispatchers.Default) {
            image.document.edit(filled)
            image.document.active.surface.reduce()
        }
        documentChanged(image)
        if (canvas.image !== image) return
        state.update { it.copy(message = Message(Res.string.fill_done, MessageAction.UNDO)) }
    }

    private fun showHistory(image: EditorImage) {
        if (canvas.image !== image) return
        val document = image.document
        state.update { it.copy(canUndo = document.canUndo, canRedo = document.canRedo, dirty = document.historyMark() != image.savedMark) }
    }

    fun undo() = step { it.undo() }

    fun redo() = step { it.redo() }

    private fun step(after: () -> Unit = {}, change: (EditDocument<ImageSurface>) -> Unit) {
        val image = canvas.image ?: return after()
        if (ui.value.busy) return after()
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                strokeJob?.join()
                // Also the cancelled ones: they read the size of the document until they end.
                selecting.children.forEach { it.join() }
                withContext(Dispatchers.Default) {
                    change(image.document)
                    image.document.layers.forEach { it.surface.reduce() }
                }
                documentChanged(image)
            } catch (e: OutOfMemoryError) {
                showMessage(Res.string.undo_out_of_memory, e)
            } finally {
                after()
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
    fun save(target: PlatformUri? = null) {
        val image = canvas.image ?: return
        val uri = target ?: image.source?.target ?: return
        export(image, Res.string.save_failed, onDenied = { if (target == null) requestSave(asNewFile = true) else afterSave = null }) { rendering, mark ->
            write(rendering, uri)
            image.savedMark = mark
            if (canvas.image === image) recovery?.saved(mark)
            showHistory(image)
            state.update { it.copy(savedTo = uri, message = Message(Res.string.saved)) }
            // Edits made during the save are not in the file, so this can ask again.
            val next = afterSave
            afterSave = null
            next?.invoke()
        }
    }

    /** `to` is the package of an app; null lets the user choose. */
    fun share(to: String? = null) {
        val image = canvas.image ?: return
        export(image, Res.string.share_failed) { rendering, _ ->
            val uri = share(rendering)
            state.update { it.copy(shared = uri, sharedTo = to) }
        }
    }

    fun shareShown() = state.update { it.copy(shared = null, sharedTo = null) }

    private fun export(image: EditorImage, failed: StringResource, onDenied: () -> Unit = {}, use: suspend (Rendering, Int) -> Unit) {
        if (ui.value.busy || ui.value.saving) return
        state.update { it.copy(busy = true, saving = true, message = null) }
        viewModelScope.launch {
            var denied = false
            try {
                strokeJob?.join()
                val mark = image.document.historyMark()
                val quality = ui.value.settings.quality
                val rendering = try {
                    withContext(Dispatchers.Default) { image.render(quality) }
                } finally {
                    state.update { it.copy(busy = false) }
                }
                use(rendering, mark)
            } catch (e: IOException) {
                afterSave = null
                showMessage(failed, e)
            } catch (e: SecurityException) {
                denied = true
                showMessage(failed, e)
            } catch (e: OutOfMemoryError) {
                afterSave = null
                showMessage(Res.string.save_out_of_memory, e)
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

        /** How far, in dp, a pointer moves with Shift before it sets the brush size. */
        const val SHIFT_DRAG_SLOP = 4f

    }
}
