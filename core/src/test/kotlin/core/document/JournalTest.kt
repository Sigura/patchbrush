package core.document

import core.IntRect
import core.LRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class JournalTest {
    /** Writes every step at once. `ends` are the lengths after the base and after each step. */
    private class Written : Journal<ArraySurface> {
        var bytes = ByteArrayOutputStream()
        val ends = mutableListOf<Int>()
        private val out get() = DataOutputStream(bytes)

        override val hasBase get() = bytes.size() > 0

        override fun start(base: () -> DocumentBase<ArraySurface>) {
            bytes = ByteArrayOutputStream()
            ends.clear()
            val taken = base()
            out.writeBase(taken, savedMark = taken.mark)
            ends += bytes.size()
        }

        override fun add(active: Int, step: () -> Step<ArraySurface>) {
            out.writeStep(active, step())
            ends += bytes.size()
        }

        fun saved(mark: Int) = out.writeSaved(mark)
    }

    private fun image(w: Int, h: Int, seed: Int) = ArraySurface(w, h) { if (it % 4 == 3) 255 else it * seed }

    private fun opened(limit: Long = 1_000_000) = EditDocument(image(10, 8, 7), "Photo", ArraySurfaces, limit)

    private fun EditDocument<ArraySurface>.content(): List<Any> = listOf(
        width, height, activeIndex, geometry, historyMark(),
        layers.map { listOf(it.id, it.name, it.place, it.visible, it.surface.data.toList()) }, flatten().data.toList(),
    )

    private fun EditDocument<ArraySurface>.stroke(area: IntRect, value: Int) {
        val surface = startStroke()
        val replaced = PixelChange(area, surface.read(area))
        surface.write(area, ByteArray(area.w * area.h * 4) { value.toByte() })
        recordStroke(surface, listOf(replaced))
    }

    private fun change(x: Int, y: Int, w: Int, h: Int, value: Int) = PixelChange(IntRect(x, y, w, h), ByteArray(w * h * 4) { value.toByte() })

    private val steps = listOf<EditDocument<ArraySurface>.() -> Unit>(
        { edit(listOf(change(1, 1, 3, 2, 90), change(6, 3, 2, 2, 200))) },
        { addLayer("Pasted", image(4, 4, 3), LRect(2.0, 1.0, 4.0, 4.0)) },
        { stroke(IntRect(0, 1, 3, 2), 50) },
        { setPlace(1, LRect(-2.0, 1.5, 8.0, 5.0)) },
        { stroke(IntRect(3, 0, 2, 2), 130) },
        { undo() },
        { redo() },
        { addLayer("Top", image(3, 3, 11), LRect(5.0, 2.0, 3.0, 3.0)) },
        { setVisible(1, false) },
        { moveLayer(2, 0) },
        { setActive(1); stroke(IntRect(2, 2, 2, 3), 10) },
        { turn(Turn.RIGHT) },
        { crop(IntRect(1, 2, 6, 5)) },
        { mergeDown(1) },
        { undo() },
        { undo() },
        { clearActive() },
        { removeLayer(0) },
        { turn(Turn.FLIP_HORIZONTAL) },
    )

    @Test
    fun replayingGivesTheSameDocumentAfterEveryStep() {
        val journal = Written()
        val doc = opened().also { it.journal = journal }
        for ((i, step) in steps.withIndex()) {
            doc.step()
            val copy = opened()
            val replayed = copy.replay(journal.bytes.toByteArray().inputStream(), ArraySurfaces)
            assertEquals("step $i", doc.content(), copy.content())
            assertEquals(journal.bytes.size().toLong(), replayed!!.bytes)
            assertEquals(opened().original.data.toList(), doc.original.data.toList())
        }
    }

    @Test
    fun aBaseTakenAfterACropAndATurnKeepsWhereTheOriginalIs() {
        val doc = opened()
        doc.crop(IntRect(1, 2, 6, 5))
        doc.turn(Turn.LEFT)
        val journal = Written()
        doc.journal = journal
        doc.stroke(IntRect(0, 0, 2, 2), 40)
        val copy = opened()
        copy.replay(journal.bytes.toByteArray().inputStream(), ArraySurfaces)
        val whole = IntRect(0, 0, 5, 6)
        assertEquals(doc.originalUnderActive()!!.read(whole).toList(), copy.originalUnderActive()!!.read(whole).toList())
    }

    @Test
    fun theHistoryGoesOnAfterAReplay() {
        val journal = Written()
        val doc = opened().also { it.journal = journal }
        for (step in steps) doc.step()
        val copy = opened()
        copy.replay(journal.bytes.toByteArray().inputStream(), ArraySurfaces)
        copy.journal = journal

        while (doc.canUndo) {
            doc.journal = null
            doc.undo()
            copy.undo()
            assertEquals(doc.content(), copy.content())
        }
        assertFalse(copy.canUndo)
        while (doc.canRedo) {
            doc.redo()
            copy.redo()
            assertEquals(doc.content(), copy.content())
        }
        doc.stroke(IntRect(0, 0, 1, 1), 1)
        copy.stroke(IntRect(0, 0, 1, 1), 1)
        assertEquals(doc.content(), copy.content())

        val again = opened()
        again.replay(journal.bytes.toByteArray().inputStream(), ArraySurfaces)
        assertEquals(doc.content(), again.content())
    }

    @Test
    fun aStepThatWasCutOffIsLeftOut() {
        val journal = Written()
        val doc = opened().also { it.journal = journal }
        val states = mutableListOf(doc.content())
        for (step in steps.take(3)) {
            doc.step()
            states += doc.content()
        }
        val all = journal.bytes.toByteArray()
        for (length in 0..all.size) {
            val copy = opened()
            val replayed = copy.replay(all.copyOf(length).inputStream(), ArraySurfaces)
            val complete = journal.ends.indexOfLast { it <= length }
            if (complete < 0) {
                assertNull(replayed)
                assertEquals(opened().content(), copy.content())
            } else {
                assertEquals(journal.ends[complete].toLong(), replayed!!.bytes)
                assertEquals("cut at $length", states[complete], copy.content())
            }
        }
    }

    @Test
    fun undoingPastTheBaseStartsAgain() {
        val doc = opened()
        doc.stroke(IntRect(0, 0, 2, 2), 10)
        doc.stroke(IntRect(2, 2, 2, 2), 20)
        doc.undo()
        val journal = Written()
        doc.journal = journal
        doc.redo()
        for (step in listOf<EditDocument<ArraySurface>.() -> Unit>({ undo() }, { undo() }, { redo() }, { stroke(IntRect(4, 4, 2, 2), 30) }, { undo() }, { undo() })) {
            doc.step()
            val copy = opened()
            assertNotNull(copy.replay(journal.bytes.toByteArray().inputStream(), ArraySurfaces))
            assertEquals(doc.content(), copy.content())
        }
    }

    @Test
    fun droppedStepsStayDropped() {
        val journal = Written()
        val doc = opened(limit = 100).also { it.journal = journal }
        for (i in 0 until 5) doc.stroke(IntRect(i, i, 4, 3), 10 * i)
        doc.undo()
        doc.undo()
        doc.redo()
        val copy = opened(limit = 100)
        copy.replay(journal.bytes.toByteArray().inputStream(), ArraySurfaces)
        assertEquals(doc.content(), copy.content())
        assertEquals(doc.canUndo, copy.canUndo)
        assertEquals(doc.canRedo, copy.canRedo)
    }

    @Test
    fun theSavedStateIsRemembered() {
        val journal = Written()
        val doc = opened().also { it.journal = journal }
        val start = doc.historyMark()
        doc.stroke(IntRect(0, 0, 2, 2), 10)
        assertEquals(start, opened().replay(journal.bytes.toByteArray().inputStream(), ArraySurfaces)!!.savedMark)
        journal.saved(doc.historyMark())
        val saved = doc.historyMark()
        doc.stroke(IntRect(1, 1, 2, 2), 20)
        assertEquals(saved, opened().replay(journal.bytes.toByteArray().inputStream(), ArraySurfaces)!!.savedMark)
        assertTrue(doc.historyMark() != saved)
    }
}
