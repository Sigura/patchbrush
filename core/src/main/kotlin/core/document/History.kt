package core.document

import core.IntRect

/** An image that edits change in place. Buffers hold 4 bytes per pixel, row-major. */
interface PixelSurface {
    fun read(area: IntRect): ByteArray
    fun write(area: IntRect, pixels: ByteArray)
}

class PixelChange(val area: IntRect, val pixels: ByteArray)

/**
 * Applies edits to a surface and takes them back. An entry stores the pixels that are not on the
 * surface at the moment, so undo and redo swap them. Above `limitBytes` the oldest entries are
 * dropped; the newest always stays.
 */
class History(private val surface: PixelSurface, private val limitBytes: Long) {
    private class Entry(val id: Int, var changes: List<PixelChange>) {
        val bytes = changes.sumOf { it.pixels.size.toLong() }
    }

    private val undoable = ArrayDeque<Entry>()
    private val redoable = ArrayDeque<Entry>()
    private var lastId = 0

    /** The state below the oldest entry. Moves up when entries are dropped. */
    private var baseMark = 0

    val canUndo: Boolean get() = undoable.isNotEmpty()
    val canRedo: Boolean get() = redoable.isNotEmpty()

    /** Equal marks mean equal pixels. */
    val mark: Int get() = undoable.lastOrNull()?.id ?: baseMark

    /** Writes `changes` as one step. Their areas must not overlap. */
    fun apply(changes: List<PixelChange>) {
        val entry = Entry(++lastId, changes)
        swap(entry)
        redoable.clear()
        undoable.addLast(entry)
        var bytes = undoable.sumOf { it.bytes }
        while (bytes > limitBytes && undoable.size > 1) {
            val dropped = undoable.removeFirst()
            bytes -= dropped.bytes
            baseMark = dropped.id
        }
    }

    fun undo() = move(undoable, redoable)

    fun redo() = move(redoable, undoable)

    private fun move(from: ArrayDeque<Entry>, to: ArrayDeque<Entry>) {
        val entry = from.lastOrNull() ?: return
        swap(entry)
        to.addLast(from.removeLast())
    }

    /** All areas or none: a write that runs out of memory takes back the ones before it. */
    private fun swap(entry: Entry) {
        val current = entry.changes.map { PixelChange(it.area, surface.read(it.area)) }
        var written = 0
        try {
            for (change in entry.changes) {
                surface.write(change.area, change.pixels)
                written++
            }
        } catch (e: Throwable) {
            for (old in current.take(written)) surface.write(old.area, old.pixels)
            throw e
        }
        entry.changes = current
    }
}
