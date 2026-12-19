package core.document

import core.IntRect
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    private class ArraySurface(val w: Int, h: Int) : PixelSurface {
        var writesUntilFailure = Int.MAX_VALUE
        val data = ByteArray(w * h * 4) { (it * 7).toByte() }

        override fun read(area: IntRect) = ByteArray(area.w * area.h * 4).also {
            for (y in 0 until area.h) {
                val from = ((area.y + y) * w + area.x) * 4
                data.copyInto(it, y * area.w * 4, from, from + area.w * 4)
            }
        }

        override fun write(area: IntRect, pixels: ByteArray) {
            if (writesUntilFailure-- == 0) throw OutOfMemoryError()
            for (y in 0 until area.h) {
                pixels.copyInto(data, ((area.y + y) * w + area.x) * 4, y * area.w * 4, (y + 1) * area.w * 4)
            }
        }
    }

    private val surface = ArraySurface(10, 8)

    private fun change(x: Int, y: Int, w: Int, h: Int, value: Int) =
        PixelChange(IntRect(x, y, w, h), ByteArray(w * h * 4) { value.toByte() })

    @Test
    fun undoAndRedoRestoreIdenticalPixels() {
        val history = History(surface, 1_000_000)
        val states = mutableListOf(surface.data.copyOf())
        val edits = listOf(
            listOf(change(1, 1, 4, 3, 11)),
            listOf(change(3, 2, 5, 5, 22), change(0, 7, 2, 1, 33)),
            listOf(change(0, 0, 10, 8, 44)),
        )
        for (edit in edits) {
            history.apply(edit)
            states.add(surface.data.copyOf())
        }
        repeat(2) {
            for (i in 2 downTo 0) {
                assertTrue(history.canUndo)
                history.undo()
                assertArrayEquals(states[i], surface.data)
            }
            assertFalse(history.canUndo)
            for (i in 1..3) {
                assertTrue(history.canRedo)
                history.redo()
                assertArrayEquals(states[i], surface.data)
            }
            assertFalse(history.canRedo)
        }
    }

    @Test
    fun aNewEditAfterUndoDropsTheRedoSteps() {
        val history = History(surface, 1_000_000)
        val start = history.mark
        history.apply(listOf(change(0, 0, 2, 2, 1)))
        val first = history.mark
        history.undo()
        assertEquals(start, history.mark)
        history.apply(listOf(change(0, 0, 2, 2, 2)))
        assertFalse(history.canRedo)
        assertNotEquals(first, history.mark)
    }

    @Test
    fun aStepThatRunsOutOfMemoryHalfwayChangesNothing() {
        val history = History(surface, 1_000_000)
        val start = surface.data.copyOf()
        val edit = listOf(change(0, 0, 2, 2, 1), change(5, 5, 2, 2, 2))
        surface.writesUntilFailure = 1
        assertThrows(OutOfMemoryError::class.java) { history.apply(edit) }
        assertArrayEquals(start, surface.data)
        assertFalse(history.canUndo)

        history.apply(edit)
        val edited = surface.data.copyOf()
        surface.writesUntilFailure = 1
        assertThrows(OutOfMemoryError::class.java) { history.undo() }
        assertArrayEquals(edited, surface.data)
        history.undo()
        assertArrayEquals(start, surface.data)
    }

    @Test
    fun overTheLimitTheOldestStepsGoAndTheirStateIsNotMistakenForTheStart() {
        val history = History(surface, limitBytes = 2 * 16)
        val start = history.mark
        repeat(3) { history.apply(listOf(change(it, 0, 2, 2, it))) }
        history.undo()
        history.undo()
        assertFalse(history.canUndo)
        assertNotEquals(start, history.mark)

        history.apply(listOf(change(0, 0, 10, 8, 9)))
        assertTrue("one step larger than the limit can still be undone", history.canUndo)
    }
}
