package core.document

import core.IntRect
import core.LRect
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import kotlin.math.min

/** A change as it was asked for. Done again on an equal document, it gives equal pixels. */
sealed class Step<out S : PixelSurface> {
    class Pixels(val changes: List<PixelChange>) : Step<Nothing>()
    class AddLayer<S : PixelSurface>(val name: String, val surface: S, val place: LRect) : Step<S>()
    class RemoveLayer(val index: Int) : Step<Nothing>()
    data object ClearActive : Step<Nothing>()
    class MoveLayer(val from: Int, val to: Int) : Step<Nothing>()
    class SetVisible(val index: Int, val visible: Boolean) : Step<Nothing>()
    class SetPlace(val index: Int, val place: LRect) : Step<Nothing>()
    class MergeDown(val index: Int) : Step<Nothing>()
    class Crop(val area: IntRect) : Step<Nothing>()
    class Rotate(val turn: Turn) : Step<Nothing>()
    data object Undo : Step<Nothing>()
    data object Redo : Step<Nothing>()
}

/** A document without its history. `mark` and `lastMark` let the history go on with the same marks. */
class DocumentBase<S : PixelSurface>(
    val width: Int, val height: Int, val layers: List<Layer<S>>, val activeIndex: Int,
    val geometry: Int, val lastGeometry: Int, val nextId: Int, val mark: Int, val lastMark: Int,
    val reshapes: List<Reshape> = emptyList(),
)

/**
 * Told about every change, on the thread that makes it. The lambdas copy pixels, so they can run
 * out of memory. They have to be called before the method returns.
 */
interface Journal<S : PixelSurface> {
    /** False at first, and again when the base could not be taken or is no longer needed. */
    val hasBase: Boolean

    /** Starts again from this state. */
    fun start(base: () -> DocumentBase<S>)

    /** `active` is the active layer before the change. Steps without a base are not needed. */
    fun add(active: Int, step: () -> Step<S>)
}

/** What [replay] has found. `bytes` is the length of the part that is complete. */
class Replayed(val savedMark: Int, val bytes: Long)

private const val VERSION = 2
private const val ROWS = 256
private const val END = 0x454E4421

private enum class Tag { PIXELS, ADD, REMOVE, CLEAR, MOVE, VISIBLE, PLACE, MERGE, CROP, TURN, UNDO, REDO, SAVED }

fun DataOutputStream.writeBase(base: DocumentBase<*>, savedMark: Int) {
    writeInt(VERSION)
    for (value in base.run { listOf(width, height, activeIndex, geometry, lastGeometry, nextId, mark, lastMark) }) writeInt(value)
    writeInt(savedMark)
    writeInt(base.layers.size)
    for (layer in base.layers) {
        writeInt(layer.id)
        writeUTF(layer.name)
        writePlace(layer.place)
        writeBoolean(layer.visible)
        writeSurface(layer.surface)
    }
    writeInt(base.reshapes.size)
    for (step in base.reshapes) {
        when (step) {
            is Reshape.Cut -> { writeBoolean(false); writeArea(step.area) }
            is Reshape.Turned -> { writeBoolean(true); writeInt(step.turn.ordinal); writeInt(step.width); writeInt(step.height) }
        }
    }
    writeInt(END)
}

fun DataOutputStream.writeStep(active: Int, step: Step<*>) {
    when (step) {
        is Step.Pixels -> {
            writeTag(Tag.PIXELS, active)
            writeInt(step.changes.size)
            for (change in step.changes) {
                writeArea(change.area)
                write(change.pixels)
            }
        }
        is Step.AddLayer -> {
            writeTag(Tag.ADD, active)
            writeUTF(step.name)
            writePlace(step.place)
            writeSurface(step.surface)
        }
        is Step.RemoveLayer -> { writeTag(Tag.REMOVE, active); writeInt(step.index) }
        is Step.ClearActive -> writeTag(Tag.CLEAR, active)
        is Step.MoveLayer -> { writeTag(Tag.MOVE, active); writeInt(step.from); writeInt(step.to) }
        is Step.SetVisible -> { writeTag(Tag.VISIBLE, active); writeInt(step.index); writeBoolean(step.visible) }
        is Step.SetPlace -> { writeTag(Tag.PLACE, active); writeInt(step.index); writePlace(step.place) }
        is Step.MergeDown -> { writeTag(Tag.MERGE, active); writeInt(step.index) }
        is Step.Crop -> { writeTag(Tag.CROP, active); writeArea(step.area) }
        is Step.Rotate -> { writeTag(Tag.TURN, active); writeInt(step.turn.ordinal) }
        is Step.Undo -> writeTag(Tag.UNDO, active)
        is Step.Redo -> writeTag(Tag.REDO, active)
    }
    writeInt(END)
}

/** The state with this mark is now in a file. */
fun DataOutputStream.writeSaved(mark: Int) {
    writeTag(Tag.SAVED, 0)
    writeInt(mark)
    writeInt(END)
}

/**
 * Brings the document to the state that was written. A step that was cut off when the process ended
 * is left out, with all after it. Null, and an unchanged document, when the base is not complete.
 */
fun <S : PixelSurface> EditDocument<S>.replay(input: InputStream, surfaces: SurfaceFactory<S>): Replayed? {
    val counted = CountingStream(input)
    val data = DataInputStream(counted)
    var savedMark = 0
    var complete = 0L
    try {
        if (data.readInt() != VERSION) return null
        val numbers = List(8) { data.readInt() }
        savedMark = data.readInt()
        val layers = List(data.readInt()) {
            val id = data.readInt()
            val name = data.readUTF()
            val place = data.readPlace()
            val visible = data.readBoolean()
            Layer(id, name, data.readSurface(surfaces), place, visible)
        }
        val reshapes = List(data.readInt()) {
            if (data.readBoolean()) Reshape.Turned(Turn.entries[data.readInt()], data.readInt(), data.readInt()) else Reshape.Cut(data.readArea())
        }
        data.readEnd()
        val (width, height, active, geometry, lastGeometry) = numbers
        restore(DocumentBase(width, height, layers, active, geometry, lastGeometry, numbers[5], numbers[6], numbers[7], reshapes))
        complete = counted.count
        while (true) {
            val tag = Tag.entries[data.read().also { if (it < 0) throw EOFException() }]
            val activeBefore = data.readInt()
            if (tag == Tag.SAVED) {
                val mark = data.readInt()
                data.readEnd()
                savedMark = mark
            } else {
                val change = data.readStep(tag, surfaces)
                data.readEnd()
                setActive(activeBefore)
                perform(change)
            }
            complete = counted.count
        }
    } catch (_: EOFException) {
        return if (complete == 0L) null else Replayed(savedMark, complete)
    }
}

private fun <S : PixelSurface> EditDocument<S>.perform(step: Step<S>) = when (step) {
    is Step.Pixels -> edit(step.changes)
    is Step.AddLayer -> addLayer(step.name, step.surface, step.place)
    is Step.RemoveLayer -> removeLayer(step.index)
    is Step.ClearActive -> clearActive()
    is Step.MoveLayer -> moveLayer(step.from, step.to)
    is Step.SetVisible -> setVisible(step.index, step.visible)
    is Step.SetPlace -> setPlace(step.index, step.place)
    is Step.MergeDown -> mergeDown(step.index)
    is Step.Crop -> crop(step.area)
    is Step.Rotate -> turn(step.turn)
    is Step.Undo -> undo()
    is Step.Redo -> redo()
}

private fun <S : PixelSurface> DataInputStream.readStep(tag: Tag, surfaces: SurfaceFactory<S>): Step<S> = when (tag) {
    Tag.PIXELS -> Step.Pixels(List(readInt()) { readArea().let { PixelChange(it, readPixels(it)) } })
    Tag.ADD -> {
        val name = readUTF()
        val place = readPlace()
        Step.AddLayer(name, readSurface(surfaces), place)
    }
    Tag.REMOVE -> Step.RemoveLayer(readInt())
    Tag.CLEAR -> Step.ClearActive
    Tag.MOVE -> Step.MoveLayer(readInt(), readInt())
    Tag.VISIBLE -> Step.SetVisible(readInt(), readBoolean())
    Tag.PLACE -> Step.SetPlace(readInt(), readPlace())
    Tag.MERGE -> Step.MergeDown(readInt())
    Tag.CROP -> Step.Crop(readArea())
    Tag.TURN -> Step.Rotate(Turn.entries[readInt()])
    Tag.UNDO -> Step.Undo
    Tag.REDO -> Step.Redo
    Tag.SAVED -> error("Not a step")
}

private fun DataOutputStream.writeTag(tag: Tag, active: Int) {
    writeByte(tag.ordinal)
    writeInt(active)
}

private fun DataInputStream.readEnd() {
    if (readInt() != END) throw EOFException("The rest is damaged")
}

private fun DataOutputStream.writeArea(area: IntRect) {
    for (value in listOf(area.x, area.y, area.w, area.h)) writeInt(value)
}

private fun DataInputStream.readArea() = IntRect(readInt(), readInt(), readInt(), readInt())

private fun DataOutputStream.writePlace(place: LRect) {
    for (value in listOf(place.x, place.y, place.w, place.h)) writeDouble(value)
}

private fun DataInputStream.readPlace() = LRect(readDouble(), readDouble(), readDouble(), readDouble())

private fun DataInputStream.readPixels(area: IntRect) = ByteArray(area.w * area.h * 4).also { readFully(it) }

/** A few rows at a time: a whole photo does not fit on the Java heap of every phone. */
private fun DataOutputStream.writeSurface(surface: PixelSurface) {
    writeInt(surface.width)
    writeInt(surface.height)
    writeBoolean(surface.isOpaque)
    for (strip in strips(surface.width, surface.height)) write(surface.read(strip))
}

private fun <S : PixelSurface> DataInputStream.readSurface(surfaces: SurfaceFactory<S>): S {
    val width = readInt()
    val height = readInt()
    return surfaces.create(width, height, readBoolean()).also {
        for (strip in strips(width, height)) it.write(strip, readPixels(strip))
    }
}

private fun strips(width: Int, height: Int) = (0 until height step ROWS).map { IntRect(0, it, width, min(ROWS, height - it)) }

private class CountingStream(input: InputStream) : FilterInputStream(input) {
    var count = 0L
        private set

    override fun read(): Int = super.read().also { if (it >= 0) count++ }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
}
