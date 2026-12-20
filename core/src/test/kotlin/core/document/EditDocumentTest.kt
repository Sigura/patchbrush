package core.document

import core.IntRect
import core.LRect
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EditDocumentTest {
    private fun opaque(w: Int, h: Int, seed: Int) = ArraySurface(w, h) { if (it % 4 == 3) 255 else it * seed }

    private fun solid(w: Int, h: Int, r: Int, g: Int, b: Int, a: Int) = ArraySurface(w, h) { intArrayOf(r, g, b, a)[it % 4] }

    private fun document(limit: Long = 1_000_000, background: ArraySurface = opaque(10, 8, 7)) =
        EditDocument(background, "Background", ArraySurfaces, limit)

    private fun change(x: Int, y: Int, w: Int, h: Int, value: Int) =
        PixelChange(IntRect(x, y, w, h), ByteArray(w * h * 4) { value.toByte() })

    private data class Content(
        val width: Int, val height: Int, val active: Int,
        val layers: List<Triple<String, LRect, Boolean>>, val pixels: List<List<Byte>>, val shown: List<Byte>,
    )

    private fun EditDocument<ArraySurface>.content() = Content(
        width, height, activeIndex, layers.map { Triple(it.name, it.place, it.visible) },
        layers.map { it.surface.data.toList() }, flatten().data.toList(),
    )

    @Test
    fun undoAndRedoOfEveryOperationRestoreTheSameDocument() {
        val operations = listOf<Pair<String, EditDocument<ArraySurface>.() -> Unit>>(
            "pixels" to { edit(listOf(change(1, 1, 3, 2, 90), change(3, 3, 2, 2, 200))) },
            "add" to { addLayer("New", opaque(3, 3, 11), LRect(1.0, 1.0, 3.0, 3.0)) },
            "remove" to { removeLayer(1) },
            "reorder" to { moveLayer(0, 2) },
            "hide" to { setVisible(1, false) },
            "place" to { setPlace(1, LRect(-2.0, 3.5, 8.0, 4.0)) },
            "merge" to { mergeDown(2) },
        )
        for ((name, operation) in operations) {
            val doc = document()
            doc.addLayer("Middle", opaque(4, 4, 3), LRect(2.0, 2.0, 4.0, 4.0))
            doc.addLayer("Top", solid(5, 5, 60, 0, 0, 120), LRect(4.0, 1.0, 5.0, 5.0))
            val before = doc.content()
            val mark = doc.historyMark()
            doc.operation()
            val after = doc.content()
            assertNotEquals(name, before, after)
            repeat(2) {
                doc.undo()
                assertEquals("undo $name", before, doc.content())
                assertEquals(mark, doc.historyMark())
                doc.redo()
                assertEquals("redo $name", after, doc.content())
                assertNotEquals(mark, doc.historyMark())
            }
        }
    }

    @Test
    fun pixelEditsAndLayerOperationsUndoInOrder() {
        val doc = document()
        val states = mutableListOf(doc.content())
        val steps = listOf<EditDocument<ArraySurface>.() -> Unit>(
            { edit(listOf(change(0, 0, 4, 4, 255))) },
            { addLayer("A", opaque(4, 4, 3)) },
            { edit(listOf(change(1, 1, 2, 2, 255))) },
            { mergeDown(1) },
            { edit(listOf(change(3, 3, 5, 5, 0))) },
        )
        for (step in steps) {
            doc.step()
            states.add(doc.content())
        }
        for (i in steps.indices.reversed()) {
            doc.undo()
            assertEquals(states[i], doc.content())
        }
        assertFalse(doc.canUndo)
        for (i in steps.indices) {
            doc.redo()
            assertEquals(states[i + 1], doc.content())
        }
    }

    @Test
    fun aRecordedStrokeIsOneStepAndKeepsTheOriginal() {
        val doc = document()
        val opened = doc.content()
        val surface = doc.startStroke()
        val area = IntRect(2, 2, 3, 3)
        val replaced = PixelChange(area, surface.read(area))
        surface.write(area, ByteArray(36) { 1 })
        doc.recordStroke(surface, listOf(replaced))
        val drawn = doc.content()
        assertEquals(opened.shown, doc.original.data.toList())
        doc.undo()
        assertEquals(opened, doc.content())
        doc.redo()
        assertEquals(drawn, doc.content())
    }

    @Test
    fun theOriginalStaysAsOpened() {
        val background = opaque(10, 8, 7)
        val opened = background.data.copyOf()
        val doc = document(background = background)
        assertSame("no copy before the first edit", background, doc.original)
        doc.edit(listOf(change(0, 0, 10, 8, 1)))
        doc.edit(listOf(change(0, 0, 10, 8, 2)))
        assertArrayEquals(opened, doc.original.data)
    }

    @Test
    fun mergingCoversBothLayersAndBlendsTheUpperOne() {
        val doc = document(background = solid(4, 4, 0, 0, 200, 255))
        // Premultiplied: red at half opacity.
        doc.addLayer("Red", solid(2, 2, 128, 0, 0, 128), LRect(3.0, 3.0, 2.0, 2.0))
        doc.mergeDown(1)
        val merged = doc.active
        assertEquals(LRect(0.0, 0.0, 5.0, 5.0), merged.place)
        fun pixel(x: Int, y: Int) = merged.surface.read(IntRect(x, y, 1, 1)).map { it.toInt() and 255 }
        assertEquals(listOf(0, 0, 200, 255), pixel(0, 0))
        assertEquals(listOf(128, 0, 100, 255), pixel(3, 3))
        assertEquals(listOf(128, 0, 0, 128), pixel(4, 4))
        assertEquals(listOf(0, 0, 0, 0), pixel(4, 0))
    }

    @Test
    fun aScaledLayerIsAveragedOrInterpolated() {
        val halves = ArraySurface(4, 2) { if (it % 4 == 3) 255 else if (it / 4 % 4 < 2) 0 else 200 }
        fun row(width: Double) = composite(listOf(Layer(1, "a", halves, LRect(0.0, 0.0, width, 1.0))), IntRect(0, 0, width.toInt(), 1))
            .filterIndexed { i, _ -> i % 4 == 0 }.map { it.toInt() and 255 }
        assertEquals("mirror images add up to the full value", 200, row(2.0).sum())
        val large = row(16.0)
        assertEquals(large.sorted(), large)
        assertEquals(0, large.first())
        assertEquals(200, large.last())
        assertTrue("the edge is smooth", large.any { it in 50..150 })
    }

    @Test
    fun theLastLayerStaysAndImpossibleMovesAreNoSteps() {
        val doc = document()
        doc.removeLayer(0)
        doc.mergeDown(0)
        doc.moveLayer(0, 1)
        doc.setVisible(0, true)
        doc.setVisible(3, false)
        assertEquals(1, doc.layers.size)
        assertFalse(doc.canUndo)
    }

    @Test
    fun overTheMemoryLimitTheOldestStepsGoFirst() {
        // Each added layer costs 64 bytes, hiding one costs nothing.
        val doc = document(limit = 130)
        doc.addLayer("A", opaque(4, 4, 1))
        doc.addLayer("B", opaque(4, 4, 2))
        doc.setVisible(2, false)
        val oldest = doc.content()
        doc.undo()
        doc.undo()
        doc.undo()
        assertFalse("nothing was dropped yet", doc.canUndo)
        repeat(3) { doc.redo() }
        assertEquals(oldest, doc.content())

        doc.addLayer("C", opaque(4, 4, 3))
        while (doc.canUndo) doc.undo()
        assertEquals(listOf("Background", "A"), doc.layers.map { it.name })
        assertNotEquals("not the state as opened", 0, doc.historyMark())
    }
}
