package core.document

import core.IntRect
import core.LRect
import core.layer.unionRect
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Makes surfaces whose pixels can be exchanged with the ones of the document. */
interface SurfaceFactory<S : PixelSurface> {
    /** Transparent. */
    fun create(width: Int, height: Int): S
    fun copy(surface: S): S
}

/** `place` is in document coordinates. It may reach beyond the document or scale the surface. */
data class Layer<S : PixelSurface>(val id: Int, val name: String, val surface: S, val place: LRect, val visible: Boolean = true)

/** Layers from bottom to top, with the undo history of everything done to them. */
class EditDocument<S : PixelSurface>(background: S, name: String, private val surfaces: SurfaceFactory<S>, limitBytes: Long) {
    private data class State<S : PixelSurface>(val width: Int, val height: Int, val layers: List<Layer<S>>, val activeIndex: Int)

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

    private val history = History(limitBytes)
    private var nextId = 1

    // Read by the UI while an edit runs on another thread.
    @Volatile
    private var state = State(background.width, background.height, listOf(layer(name, background, fullSize(background))), 0)

    /** The background as opened. Copied when its pixels change for the first time. */
    @Volatile
    var original: S = background
        private set

    val width: Int get() = state.width
    val height: Int get() = state.height
    val layers: List<Layer<S>> get() = state.layers
    val activeIndex: Int get() = state.activeIndex
    val active: Layer<S> get() = state.run { layers[activeIndex] }

    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    /** Names the current state: equal marks of one document mean equal content. */
    fun historyMark(): Int = history.mark

    fun undo() = history.undo()

    fun redo() = history.redo()

    /** Writes to the surface of the active layer, in its own pixels, as one step. */
    fun edit(changes: List<PixelChange>) {
        history.apply(PixelEdit(startStroke(), changes))
    }

    /** The surface of the active layer, to be drawn on directly. [recordStroke] makes that a step. */
    fun startStroke(): S {
        val surface = active.surface
        if (surface === original) original = surfaces.copy(surface)
        return surface
    }

    /** `replaced` holds what the stroke has overwritten. */
    fun recordStroke(surface: S, replaced: List<PixelChange>) = history.record(PixelEdit(surface, replaced))

    /** Not a step of the history. */
    fun setActive(index: Int) {
        if (index in layers.indices) state = state.copy(activeIndex = index)
    }

    /** Adds a layer above the active one and makes it active. */
    fun addLayer(name: String, surface: S, place: LRect = fullSize(surface)) = structural {
        copy(layers = layers.toMutableList().apply { add(activeIndex + 1, layer(name, surface, place)) }, activeIndex = activeIndex + 1)
    }

    /** The last layer stays. */
    fun removeLayer(index: Int) {
        if (layers.size < 2 || index !in layers.indices) return
        structural { copy(layers = layers.filterIndexed { i, _ -> i != index }, activeIndex = max(0, index - 1)) }
    }

    fun moveLayer(from: Int, to: Int) {
        if (from == to || from !in layers.indices || to !in layers.indices) return
        structural { copy(layers = layers.toMutableList().apply { add(to, removeAt(from)) }, activeIndex = to) }
    }

    fun setVisible(index: Int, visible: Boolean) {
        if (index !in layers.indices || layers[index].visible == visible) return
        structural { copy(layers = layers.replaced(index, layers[index].copy(visible = visible))) }
    }

    fun setPlace(index: Int, place: LRect) {
        if (index !in layers.indices || layers[index].place == place) return
        structural { copy(layers = layers.replaced(index, layers[index].copy(place = place))) }
    }

    /** Merges a layer into the one below. A hidden one of the two adds nothing to the result. */
    fun mergeDown(index: Int) {
        if (index < 1 || index !in layers.indices) return
        val lower = layers[index - 1]
        val parts = listOf(lower, layers[index]).filter { it.visible }
        val area = outerRect(parts.map { it.place }.reduceOrNull(::unionRect) ?: lower.place)
        val merged = lower.copy(
            surface = render(parts, area),
            place = LRect(area.x.toDouble(), area.y.toDouble(), area.w.toDouble(), area.h.toDouble()),
            visible = true,
        )
        structural { copy(layers = layers.replaced(index - 1, merged).filterIndexed { i, _ -> i != index }, activeIndex = index - 1) }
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

    private fun render(layers: List<Layer<S>>, area: IntRect): S {
        val out = surfaces.create(area.w, area.h)
        for (y in 0 until area.h step STRIP) {
            val h = min(STRIP, area.h - y)
            out.write(IntRect(0, y, area.w, h), composite(layers, IntRect(area.x, area.y + y, area.w, h)))
        }
        return out
    }

    private fun layer(name: String, surface: S, place: LRect) = Layer(nextId++, name, surface, place)

    private fun fullSize(s: S) = LRect(0.0, 0.0, s.width.toDouble(), s.height.toDouble())

    private fun structural(change: State<S>.() -> State<S>) = history.apply(StateEdit(state.change()))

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
