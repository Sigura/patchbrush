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
    private val surface = ArraySurface(10, 8)

    private fun change(x: Int, y: Int, w: Int, h: Int, value: Int) =
        PixelChange(IntRect(x, y, w, h), ByteArray(w * h * 4) { value.toByte() })

    @Test
    fun undoAndRedoRestoreIdenticalPixels() {
        val history = History(1_000_000)
        val states = mutableListOf(surface.data.copyOf())
        val edits = listOf(
            listOf(change(1, 1, 4, 3, 11)),
            listOf(change(3, 2, 5, 5, 22), change(0, 7, 2, 1, 33)),
            listOf(change(0, 0, 10, 8, 44)),
        )
        for (edit in edits) {
            history.apply(PixelEdit(surface, edit))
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
        val history = History(1_000_000)
        val start = history.mark
        history.apply(PixelEdit(surface, listOf(change(0, 0, 2, 2, 1))))
        val first = history.mark
        history.undo()
        assertEquals(start, history.mark)
        history.apply(PixelEdit(surface, listOf(change(0, 0, 2, 2, 2))))
        assertFalse(history.canRedo)
        assertNotEquals(first, history.mark)
    }

    @Test
    fun aStepThatRunsOutOfMemoryHalfwayChangesNothing() {
        val history = History(1_000_000)
        val start = surface.data.copyOf()
        val edit = listOf(change(0, 0, 2, 2, 1), change(5, 5, 2, 2, 2))
        surface.writesUntilFailure = 1
        assertThrows(OutOfMemoryError::class.java) { history.apply(PixelEdit(surface, edit)) }
        assertArrayEquals(start, surface.data)
        assertFalse(history.canUndo)

        history.apply(PixelEdit(surface, edit))
        val edited = surface.data.copyOf()
        surface.writesUntilFailure = 1
        assertThrows(OutOfMemoryError::class.java) { history.undo() }
        assertArrayEquals(edited, surface.data)
        history.undo()
        assertArrayEquals(start, surface.data)
    }

    @Test
    fun overTheLimitTheOldestStepsGoAndTheirStateIsNotMistakenForTheStart() {
        val history = History(limitBytes = 2 * 16)
        val start = history.mark
        repeat(3) { history.apply(PixelEdit(surface, listOf(change(it, 0, 2, 2, it)))) }
        history.undo()
        history.undo()
        assertFalse(history.canUndo)
        assertNotEquals(start, history.mark)

        history.apply(PixelEdit(surface, listOf(change(0, 0, 10, 8, 9))))
        assertTrue("one step larger than the limit can still be undone", history.canUndo)
    }
}
