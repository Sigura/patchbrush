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
    fun aCopyTakesTheSelectedPartOfOneLayerAndIsTransparentElsewhere() {
        val doc = document()
        val top = opaque(4, 4, 11)
        doc.addLayer("Top", top, LRect(7.0, 1.0, 4.0, 4.0))
        assertEquals("also what is outside the document", IntRect(7, 1, 4, 4), doc.copyArea(1, null))
        assertEquals(top.data.toList(), doc.copyLayer(1, IntRect(7, 1, 4, 4), null).data.toList())

        val mask = ByteArray(80).also { for (i in listOf(8 + 2 * 10, 9 + 3 * 10, 0)) it[i] = 1 }
        val area = doc.copyArea(1, mask)!!
        assertEquals(IntRect(7, 1, 3, 3), area)
        val copy = doc.copyLayer(1, area, mask)
        for (y in 0 until 3) for (x in 0 until 3) {
            val selected = x == 1 && y == 1 || x == 2 && y == 2
            val expected = if (selected) top.read(IntRect(x, y, 1, 1)).toList() else List<Byte>(4) { 0 }
            assertEquals("$x, $y", expected, copy.read(IntRect(x, y, 1, 1)).toList())
        }
        assertEquals(null, doc.copyArea(1, ByteArray(80).also { it[0] = 1 }))
        assertEquals(null, doc.copyArea(1, ByteArray(80)))
    }

    @Test
    fun undoAndRedoOfEveryOperationRestoreTheSameDocument() {
        val operations = listOf<Pair<String, EditDocument<ArraySurface>.() -> Unit>>(
            "pixels" to { edit(listOf(change(1, 1, 3, 2, 90), change(3, 3, 2, 2, 200))) },
            "add" to { addLayer("New", opaque(3, 3, 11), LRect(1.0, 1.0, 3.0, 3.0)) },
            "remove" to { removeLayer(1) },
            "clear" to { clearActive() },
            "reorder" to { moveLayer(0, 2) },
            "hide" to { setVisible(1, false) },
            "place" to { setPlace(1, LRect(-2.0, 3.5, 8.0, 4.0)) },
            "merge" to { mergeDown(2) },
            "crop" to { crop(IntRect(3, 1, 5, 4)) },
            "rotate right" to { turn(Turn.RIGHT) },
            "rotate left" to { turn(Turn.LEFT) },
            "flip horizontally" to { turn(Turn.FLIP_HORIZONTAL) },
            "flip vertically" to { turn(Turn.FLIP_VERTICAL) },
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
    fun drawingOnAScaledLayerIsOneStepAndKeepsTheFullPixelsForUndo() {
        val doc = document()
        val large = opaque(8, 8, 5)
        doc.addLayer("Scaled", large, LRect(2.0, 2.0, 4.0, 4.0))
        val scaled = doc.content()
        doc.edit(listOf(change(0, 0, 4, 1, 200)))
        assertEquals(4, doc.active.surface.width)
        val drawn = doc.content()
        doc.undo()
        assertSame(large, doc.active.surface)
        assertEquals(scaled, doc.content())
        doc.redo()
        assertEquals(drawn, doc.content())

        doc.undo()
        doc.startStroke()
        doc.cancelStroke()
        assertEquals("a cancelled stroke leaves nothing", scaled, doc.content())
        assertTrue(doc.canRedo)
    }

    @Test
    fun turningMovesEveryPixelToItsPlace() {
        val background = ArraySurface(3, 2) { if (it % 4 == 3) 255 else it / 4 }
        fun shown(vararg turns: Turn): List<List<Int>> {
            val doc = document(background = ArraySurface(3, 2) { background.data[it].toInt() })
            turns.forEach(doc::turn)
            return doc.flatten().data.toList().chunked(4).map { it[0].toInt() }.chunked(doc.width)
        }
        assertEquals(listOf(listOf(0, 1, 2), listOf(3, 4, 5)), shown())
        assertEquals(listOf(listOf(3, 0), listOf(4, 1), listOf(5, 2)), shown(Turn.RIGHT))
        assertEquals(listOf(listOf(2, 5), listOf(1, 4), listOf(0, 3)), shown(Turn.LEFT))
        assertEquals(listOf(listOf(2, 1, 0), listOf(5, 4, 3)), shown(Turn.FLIP_HORIZONTAL))
        assertEquals(listOf(listOf(3, 4, 5), listOf(0, 1, 2)), shown(Turn.FLIP_VERTICAL))
        assertEquals(shown(), shown(Turn.RIGHT, Turn.RIGHT, Turn.RIGHT, Turn.RIGHT))
    }

    @Test
    fun turningOrCroppingTheDocumentShowsTheSameAsDoingItToTheFlatImage() {
        fun layered() = document().also {
            it.addLayer("A", opaque(4, 4, 3), LRect(-2.0, 1.0, 4.0, 4.0))
            it.addLayer("B", solid(3, 2, 60, 0, 0, 120), LRect(6.0, 5.0, 3.0, 2.0))
        }
        val operations = Turn.entries.map { t -> { doc: EditDocument<ArraySurface> -> doc.turn(t) } } +
            { doc: EditDocument<ArraySurface> -> doc.crop(IntRect(1, 2, 7, 4)) }
        for (operation in operations) {
            val layered = layered()
            val flat = document(background = layered.flatten())
            operation(layered)
            operation(flat)
            assertEquals(flat.width to flat.height, layered.width to layered.height)
            assertArrayEquals(flat.flatten().data, layered.flatten().data)
        }
    }

    @Test
    fun noLayerGrowsBeyondWhatCanBeDrawn() {
        val doc = EditDocument(opaque(10, 8, 7), "Background", ArraySurfaces, 1_000_000, SizeLimit(side = 30, pixels = 200))
        doc.addLayer("A", opaque(10, 8, 3), LRect(8.0, 6.0, 10.0, 8.0))
        doc.setPlace(1, LRect(0.0, 0.0, 20.0, 16.0))
        assertEquals("320 pixels are too many", 10.0, doc.active.place.w, 0.0)
        val shown = doc.flatten().data
        doc.mergeDown(1)
        assertEquals("both together would take 18 x 14", LRect(0.0, 0.0, 10.0, 8.0), doc.active.place)
        assertArrayEquals(shown, doc.flatten().data)
    }

    @Test
    fun theGeometryFollowsCropsAndTurnsThroughUndo() {
        val doc = document()
        val start = doc.geometry
        doc.edit(listOf(change(0, 0, 2, 2, 1)))
        assertEquals(start, doc.geometry)
        doc.turn(Turn.FLIP_HORIZONTAL)
        val flipped = doc.geometry
        assertNotEquals(start, flipped)
        doc.undo()
        assertEquals(start, doc.geometry)
        doc.redo()
        assertEquals(flipped, doc.geometry)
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
    fun theOriginalUnderTheBackgroundFollowsCropsTurnsAndMovesOfIt() {
        val doc = document()
        val untouched = document()
        doc.edit(listOf(change(0, 0, 10, 8, 1)))
        for (it in listOf(doc, untouched)) {
            it.crop(IntRect(1, 2, 7, 5))
            it.turn(Turn.RIGHT)
            it.turn(Turn.FLIP_HORIZONTAL)
            it.setPlace(0, LRect(2.0, -1.0, 5.0, 7.0))
        }
        doc.addLayer("Top", opaque(5, 7, 3))
        assertEquals(null, doc.originalUnderActive())
        doc.setPlace(1, LRect(1.0, 1.0, 5.0, 7.0))
        doc.moveLayer(1, 0)
        doc.setActive(1)
        val whole = IntRect(0, 0, 5, 7)
        assertEquals(untouched.layers[0].surface.data.toList(), doc.originalUnderActive()!!.read(whole).toList())
        val part = IntRect(3, 4, 2, 3)
        assertEquals(untouched.layers[0].surface.read(part).toList(), doc.originalUnderActive()!!.read(part).toList())
        repeat(7) { doc.undo() }
        assertEquals(document().layers[0].surface.data.toList(), doc.originalUnderActive()!!.read(IntRect(0, 0, 10, 8)).toList())
    }

    @Test
    fun theOriginalIsScaledWithTheBackground() {
        val doc = document()
        val untouched = document()
        doc.edit(listOf(change(0, 0, 10, 8, 1)))
        for (it in listOf(doc, untouched)) it.setPlace(0, LRect(-3.0, 1.0, 20.0, 12.0))
        doc.startStroke()
        val box = IntRect(-3, 1, 20, 12)
        assertEquals(box, doc.active.box)
        assertEquals(untouched.copyLayer(0, box, null).data.toList(), doc.originalUnderActive()!!.read(IntRect(0, 0, 20, 12)).toList())
        doc.cancelStroke()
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
