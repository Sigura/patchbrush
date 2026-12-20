package core.document

import core.IntRect

/** An image that edits change in place. Buffers hold 4 bytes per pixel, row-major. */
interface PixelSurface {
    val width: Int
    val height: Int

    /** True only when no pixel is transparent. */
    val isOpaque: Boolean get() = false
    fun read(area: IntRect): ByteArray
    fun write(area: IntRect, pixels: ByteArray)
}

class PixelChange(val area: IntRect, val pixels: ByteArray)

/**
 * One step of the history. It holds what is not in the document at the moment, so applying it,
 * undoing it and redoing it are all the same exchange. A failed swap must change nothing.
 */
interface Edit {
    val bytes: Long
    fun swap()
}

/** Above `limitBytes` the oldest steps are dropped; the newest always stays. */
class History(private val limitBytes: Long) {
    private class Entry(val id: Int, val edit: Edit)

    private val undoable = ArrayDeque<Entry>()
    private val redoable = ArrayDeque<Entry>()
    private var lastId = 0
    val lastMark: Int get() = lastId

    /** The state below the oldest entry. Moves up when entries are dropped. */
    private var baseMark = 0

    val canUndo: Boolean get() = undoable.isNotEmpty()
    val canRedo: Boolean get() = redoable.isNotEmpty()

    /** Equal marks mean equal pixels. */
    val mark: Int get() = undoable.lastOrNull()?.id ?: baseMark

    /** Forgets all steps. The state now has the mark `mark`, and new marks come after `last`. */
    fun reset(mark: Int, last: Int) {
        undoable.clear()
        redoable.clear()
        baseMark = mark
        lastId = last
    }

    fun apply(edit: Edit) {
        edit.swap()
        record(edit)
    }

    /** Adds a step that is already in the document. */
    fun record(edit: Edit) {
        redoable.clear()
        undoable.addLast(Entry(++lastId, edit))
        var bytes = undoable.sumOf { it.edit.bytes }
        while (bytes > limitBytes && undoable.size > 1) {
            val dropped = undoable.removeFirst()
            bytes -= dropped.edit.bytes
            baseMark = dropped.id
        }
    }

    fun undo() = move(undoable, redoable)

    fun redo() = move(redoable, undoable)

    private fun move(from: ArrayDeque<Entry>, to: ArrayDeque<Entry>) {
        val entry = from.lastOrNull() ?: return
        entry.edit.swap()
        to.addLast(from.removeLast())
    }
}

/** New pixels for areas of one surface. The areas must not overlap. */
class PixelEdit(private val surface: PixelSurface, private var changes: List<PixelChange>) : Edit {
    override val bytes = changes.sumOf { it.pixels.size.toLong() }

    /** All areas or none: when a write runs out of memory, it and the ones before it are taken back. */
    override fun swap() {
        val current = changes.map { PixelChange(it.area, surface.read(it.area)) }
        var written = 0
        try {
            for (change in changes) {
                surface.write(change.area, change.pixels)
                written++
            }
        } catch (e: Throwable) {
            for (old in current.take(written + 1)) surface.write(old.area, old.pixels)
            throw e
        }
        changes = current
    }
}
