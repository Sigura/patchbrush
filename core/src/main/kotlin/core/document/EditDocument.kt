package core.document

import core.IntRect
import core.LRect
import core.intersect
import core.layer.unionRect
import core.mask.maskBounds
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Makes surfaces whose pixels can be exchanged with the ones of the document. */
interface SurfaceFactory<S : PixelSurface> {
    /** Transparent, unless `opaque` promises that opaque pixels will be written everywhere. */
    fun create(width: Int, height: Int, opaque: Boolean = false): S
    fun copy(surface: S): S
}

/** `place` is in document coordinates. It may reach beyond the document or scale the surface. */
data class Layer<S : PixelSurface>(val id: Int, val name: String, val surface: S, val place: LRect, val visible: Boolean = true) {
    /** The whole pixels the layer takes in the document. Pixel tools work in these. */
    val box: IntRect
        get() = IntRect(place.x.roundToInt(), place.y.roundToInt(), max(1, place.w.roundToInt()), max(1, place.h.roundToInt()))

    /** One pixel of the surface is one pixel of the document. */
    val isBaked: Boolean get() = place == box.toPlace() && surface.width == box.w && surface.height == box.h
}

private fun IntRect.toPlace() = LRect(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble())

/** The largest surface the device can draw. */
data class SizeLimit(val side: Int, val pixels: Long) {
    fun allows(w: Int, h: Int) = max(w, h) <= side && w.toLong() * h <= pixels
}

/** Layers from bottom to top, with the undo history of everything done to them. */
class EditDocument<S : PixelSurface>(
    background: S,
    name: String,
    private val surfaces: SurfaceFactory<S>,
    limitBytes: Long,
    private val sizeLimit: SizeLimit = SizeLimit(Int.MAX_VALUE, Long.MAX_VALUE),
) {
    private data class State<S : PixelSurface>(
        val width: Int, val height: Int, val layers: List<Layer<S>>, val activeIndex: Int, val geometry: Int = 0,
        val originalPlace: OriginalPlace,
    )

    /** Structural changes replace the state and never touch the pixels of a surface in it. */
    private inner class StateEdit(private var other: State<S>) : Edit {
        override val bytes: Long = run {
            val before = state.layers.map { it.surface }
            val after = other.layers.map { it.surface }
            ((before - after.toSet()) + (after - before.toSet())).sumOf { it.width * it.height * 4L }
        }

        override fun swap() {
            other = state.also { state = other }
        }
    }

    /** A stroke on a scaled layer, together with the scaling of its pixels that it needed. */
    private class BakedEdit(private val bake: Edit, private val pixels: Edit) : Edit {
        override val bytes = bake.bytes + pixels.bytes
        private var applied = true

        override fun swap() {
            val (first, second) = if (applied) pixels to bake else bake to pixels
            first.swap()
            try {
                second.swap()
            } catch (e: Throwable) {
                first.swap()
                throw e
            }
            applied = !applied
        }
    }

    private val history = History(limitBytes)

    /** The scaling that the current stroke has put into the pixels of its layer. */
    private var bake: Edit? = null
    private var nextId = 1
    private var lastGeometry = 0

    /** Follows the changes, so that they can be repeated later. */
    var journal: Journal<S>? = null

    /** How many steps since the base of the journal can be undone and redone. */
    private var journalUndo = 0
    private var journalRedo = 0

    // Read by the UI while an edit runs on another thread.
    @Volatile
    private var state = State(background.width, background.height, listOf(layer(name, background, fullSize(background))), 0, 0, OriginalPlace(fullSize(background)))

    /** The background as opened. Copied when its pixels change for the first time. */
    @Volatile
    var original: S = background
        private set

    /** The layer the image was opened into, wherever it is moved. */
    private val backgroundId = state.layers[0].id

    val width: Int get() = state.width
    val height: Int get() = state.height
    val layers: List<Layer<S>> get() = state.layers
    val activeIndex: Int get() = state.activeIndex
    val active: Layer<S> get() = state.run { layers[activeIndex] }

    /** Another number after a crop or a turn, and the old one again after its undo: positions in the document moved. */
    val geometry: Int get() = state.geometry

    /** True when no pixel of the flattened document can be transparent. */
    val isOpaque: Boolean get() = isCovered(layers, IntRect(0, 0, width, height))

    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    /** Names the current state: equal marks of one document mean equal content. */
    fun historyMark(): Int = history.mark

    fun undo() {
        if (!canUndo) return
        history.undo()
        if (journalUndo == 0 || journal?.hasBase == false) return startJournal()
        journalUndo--
        journalRedo++
        journal?.add(activeIndex) { Step.Undo }
    }

    fun redo() {
        if (!canRedo) return
        history.redo()
        if (journalRedo == 0 || journal?.hasBase == false) return startJournal()
        journalRedo--
        journalUndo++
        journal?.add(activeIndex) { Step.Redo }
    }

    private fun beforeChange() {
        if (journal?.hasBase == false) startJournal()
    }

    /** For a state that cannot be reached by steps from the base, too. */
    private fun startJournal() {
        clearJournalSteps()
        journal?.start(::base)
    }

    private fun clearJournalSteps() {
        journalUndo = 0
        journalRedo = 0
    }

    private fun journalStep(active: Int, step: () -> Step<S>) {
        // A save during the change can have removed the base.
        if (journal?.hasBase == false) return startJournal()
        journalUndo++
        journalRedo = 0
        journal?.add(active, step)
    }

    private fun base() = state.run {
        // Once copied, the original never changes, so it needs no further copy.
        val copies = layers.map {
            val copy = surfaces.copy(it.surface)
            if (it.surface === original) original = copy
            it.copy(surface = copy)
        }
        DocumentBase(width, height, copies, activeIndex, geometry, lastGeometry, nextId, history.mark, history.lastMark, originalPlace)
    }

    /** What is visible, as a document with one layer. Later edits do not change it. */
    fun flattened(): DocumentBase<S> {
        val flat = Layer(layers[0].id, layers[0].name, snapshot(), LRect(0.0, 0.0, width.toDouble(), height.toDouble()))
        return DocumentBase(width, height, listOf(flat), 0, geometry, lastGeometry, nextId, history.mark, history.lastMark, state.originalPlace)
    }

    /** Replaces the document and forgets its history. [original] stays. */
    internal fun restore(base: DocumentBase<S>) {
        state = base.run { State(width, height, layers, activeIndex, geometry, originalPlace) }
        lastGeometry = base.lastGeometry
        nextId = base.nextId
        history.reset(base.mark, base.lastMark)
        clearJournalSteps()
    }

    /** Writes to the surface of the active layer as one step, in pixels of its box. */
    fun edit(changes: List<PixelChange>) = edit { changes }

    fun edit(changes: (Layer<S>) -> List<PixelChange>) {
        val surface = startStroke()
        try {
            val new = changes(active)
            val edit = PixelEdit(surface, new)
            if (edit.bytes == 0L) return cancelStroke()
            edit.swap()
            record(edit)
            journalStep(activeIndex) { Step.Pixels(new) }
        } catch (e: Throwable) {
            cancelStroke()
            throw e
        }
    }

    /**
     * The surface of the active layer, to be drawn on directly. A scaled layer gets its scaling put
     * into pixels first. End with [recordStroke] or [cancelStroke].
     */
    fun startStroke(): S {
        beforeChange()
        val layer = active
        if (!layer.isBaked) {
            val place = layer.box.toPlace()
            val baked = layer.copy(surface = render(listOf(layer.copy(place = place, visible = true)), layer.box), place = place)
            bake = StateEdit(state.copy(layers = layers.replaced(activeIndex, baked))).also { it.swap() }
        }
        val surface = active.surface
        if (surface === original) original = surfaces.copy(surface)
        return surface
    }

    /**
     * The opened image under the active layer, in pixels of its box, for an eraser that brings it back.
     * Follows crops, turns and moves of that layer. Null when the active layer is not the one the image
     * was opened into. Call after [startStroke].
     */
    fun originalUnderActive(): PixelSurface? {
        val s = state
        val layer = s.layers[s.activeIndex]
        if (layer.id != backgroundId) return null
        val box = layer.box
        return PlacedOriginal(original, s.originalPlace, box.x, box.y, box.w, box.h)
    }

    /** Makes what was drawn since [startStroke] one step. `replaced` holds what it has overwritten. */
    fun recordStroke(surface: S, replaced: List<PixelChange>) {
        record(PixelEdit(surface, replaced))
        journalStep(activeIndex) { Step.Pixels(replaced.map { PixelChange(it.area, surface.read(it.area)) }) }
    }

    /** For a stroke that changed nothing or was taken back. */
    fun cancelStroke() {
        bake?.swap()
        bake = null
    }

    private fun record(pixels: PixelEdit) {
        history.record(bake?.let { BakedEdit(it, pixels) } ?: pixels)
        bake = null
    }

    /** Not a step of the history. */
    fun setActive(index: Int) {
        if (index in layers.indices) state = state.copy(activeIndex = index)
    }

    /** Adds a layer above the active one and makes it active. */
    fun addLayer(name: String, surface: S, place: LRect = fullSize(surface)) = structural({ Step.AddLayer(name, surfaces.copy(surface), place) }) {
        copy(layers = layers.toMutableList().apply { add(activeIndex + 1, layer(name, surface, place)) }, activeIndex = activeIndex + 1)
    }

    /** The last layer stays. */
    fun removeLayer(index: Int) {
        if (layers.size < 2 || index !in layers.indices) return
        structural({ Step.RemoveLayer(index) }) { copy(layers = layers.filterIndexed { i, _ -> i != index }, activeIndex = max(0, index - 1)) }
    }

    /** Makes the whole active layer transparent. */
    fun clearActive() = structural({ Step.ClearActive }) {
        val cleared = active.copy(surface = surfaces.create(active.surface.width, active.surface.height))
        copy(layers = layers.replaced(activeIndex, cleared))
    }

    fun moveLayer(from: Int, to: Int) {
        if (from == to || from !in layers.indices || to !in layers.indices) return
        structural({ Step.MoveLayer(from, to) }) { copy(layers = layers.toMutableList().apply { add(to, removeAt(from)) }, activeIndex = to) }
    }

    fun setVisible(index: Int, visible: Boolean) {
        if (index !in layers.indices || layers[index].visible == visible) return
        structural({ Step.SetVisible(index, visible) }) { copy(layers = layers.replaced(index, layers[index].copy(visible = visible))) }
    }

    /** False when a layer of this size could not be drawn on or merged. */
    fun allows(place: LRect): Boolean = sizeLimit.allows(ceil(place.w).toInt(), ceil(place.h).toInt())

    fun setPlace(index: Int, place: LRect) {
        if (index !in layers.indices || layers[index].place == place || !allows(place)) return
        val old = layers[index].place
        structural({ Step.SetPlace(index, place) }) {
            val moved = if (layers[index].id != backgroundId) originalPlace else originalPlace.copy(place = originalPlace.place.let {
                LRect(
                    place.x + (it.x - old.x) * place.w / old.w, place.y + (it.y - old.y) * place.h / old.h,
                    it.w * place.w / old.w, it.h * place.h / old.h,
                )
            })
            copy(layers = layers.replaced(index, layers[index].copy(place = place)), originalPlace = moved)
        }
    }

    /**
     * Merges a layer into the one below. A hidden one of the two adds nothing to the result. When
     * both together are too large for one surface, the parts outside the document are cut off.
     */
    fun mergeDown(index: Int) {
        if (index < 1 || index !in layers.indices) return
        val lower = layers[index - 1]
        val parts = listOf(lower, layers[index]).filter { it.visible }
        val whole = outerRect(parts.map { it.place }.reduceOrNull(::unionRect) ?: lower.place)
        val page = IntRect(0, 0, width, height)
        val area = if (sizeLimit.allows(whole.w, whole.h)) whole else intersect(whole, page) ?: page
        val merged = lower.copy(
            surface = render(parts, area),
            place = LRect(area.x.toDouble(), area.y.toDouble(), area.w.toDouble(), area.h.toDouble()),
            visible = true,
        )
        structural({ Step.MergeDown(index) }) {
            copy(layers = layers.replaced(index - 1, merged).filterIndexed { i, _ -> i != index }, activeIndex = index - 1)
        }
    }

    /** Keeps the part of every layer inside `area`. A layer outside of it becomes one transparent pixel. */
    fun crop(area: IntRect) {
        if (area == IntRect(0, 0, width, height)) return
        val cropped = layers.map { layer ->
            val part = intersect(layer.box, area)
            val surface = when {
                part == null -> surfaces.create(1, 1)
                part == layer.box && layer.isBaked -> layer.surface
                else -> render(listOf(layer.copy(place = layer.box.toPlace(), visible = true)), part)
            }
            val at = part ?: IntRect(area.x, area.y, 1, 1)
            layer.copy(surface = surface, place = at.copy(x = at.x - area.x, y = at.y - area.y).toPlace())
        }
        structural({ Step.Crop(area) }) { copy(width = area.w, height = area.h, layers = cropped, geometry = ++lastGeometry, originalPlace = originalPlace.copy(place = originalPlace.place.run { copy(x = x - area.x, y = y - area.y) })) }
    }

    /** Rotates or mirrors the whole document. */
    fun turn(turn: Turn) {
        val turned = layers.map { layer ->
            val surface = layer.surface
            val target = if (turn.swapsSides) {
                surfaces.create(surface.height, surface.width, surface.isOpaque)
            } else {
                surfaces.create(surface.width, surface.height, surface.isOpaque)
            }
            turnPixels(surface, target, turn)
            layer.copy(surface = target, place = turn.place(layer.place, width.toDouble(), height.toDouble()))
        }
        structural({ Step.Rotate(turn) }) {
            val at = OriginalPlace(turn.place(originalPlace.place, width.toDouble(), height.toDouble()), originalPlace.turns + turn)
            val next = copy(layers = turned, geometry = ++lastGeometry, originalPlace = at)
            if (turn.swapsSides) next.copy(width = height, height = width) else next
        }
    }

    /** The visible layers in the size of the document; a layer's own surface when nothing would change. */
    fun flatten(): S {
        val s = state
        val only = s.layers.singleOrNull { it.visible }
        if (only != null && only.place == LRect(0.0, 0.0, s.width.toDouble(), s.height.toDouble()) &&
            only.surface.width == s.width && only.surface.height == s.height
        ) return only.surface
        return render(s.layers, IntRect(0, 0, s.width, s.height))
    }

    /** Like [flatten], but never a surface that later edits change. */
    fun snapshot(): S {
        val flat = flatten()
        return if (layers.any { it.surface === flat }) surfaces.copy(flat) else flat
    }

    /** The part of the document that a copy of a layer takes: all of the layer, or what `mask` selects of it. Null when they do not meet. */
    fun copyArea(index: Int, mask: ByteArray?): IntRect? {
        val box = layers[index].box
        return if (mask == null) box else maskBounds(mask, width, height)?.let { intersect(it, box) }
    }

    /** One layer in `area`, see [copyArea], also when it is hidden. Transparent where `mask` selects nothing. */
    fun copyLayer(index: Int, area: IntRect, mask: ByteArray?): S {
        val layer = layers[index]
        return render(listOf(layer.copy(place = layer.box.toPlace(), visible = true)), area, mask)
    }

    private fun isCovered(layers: List<Layer<S>>, area: IntRect) = layers.any {
        val p = it.place
        it.visible && it.surface.isOpaque &&
            p.x <= area.x && p.y <= area.y && p.x + p.w >= area.x + area.w && p.y + p.h >= area.y + area.h
    }

    private fun render(layers: List<Layer<S>>, area: IntRect, mask: ByteArray? = null): S {
        val out = surfaces.create(area.w, area.h, mask == null && isCovered(layers, area))
        for (y in 0 until area.h step STRIP) {
            val h = min(STRIP, area.h - y)
            val strip = IntRect(area.x, area.y + y, area.w, h)
            val pixels = composite(layers, strip)
            if (mask != null) keepSelected(pixels, strip, mask, width)
            out.write(IntRect(0, y, area.w, h), pixels)
        }
        return out
    }

    private fun layer(name: String, surface: S, place: LRect) = Layer(nextId++, name, surface, place)

    private fun fullSize(s: S) = LRect(0.0, 0.0, s.width.toDouble(), s.height.toDouble())

    private fun structural(step: () -> Step<S>, change: State<S>.() -> State<S>) {
        beforeChange()
        val before = activeIndex
        history.apply(StateEdit(state.change()))
        journalStep(before, step)
    }

    private companion object {
        /** Rows composited at once: a whole photo does not fit on the Java heap of every phone. */
        const val STRIP = 256
    }
}

private fun <T> List<T>.replaced(index: Int, item: T) = mapIndexed { i, old -> if (i == index) item else old }

private fun outerRect(r: LRect): IntRect {
    val x = floor(r.x).toInt()
    val y = floor(r.y).toInt()
    return IntRect(x, y, max(1, ceil(r.x + r.w).toInt() - x), max(1, ceil(r.y + r.h).toInt() - y))
}
