package core.session

import core.IntRect
import core.document.ArraySurface
import core.document.ArraySurfaces
import core.document.EditDocument
import core.session.EditOperation.CropToRatio
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

class EditSessionTest {
    private val photo = ArraySurface(40, 30) { if (it % 4 == 3) 255 else it * 7 }
    private val written = mutableMapOf<String, ArraySurface>()
    private val held = mutableListOf<Long>()
    private var failure: Throwable? = null
    private var time = 0L
    private var ids = 0

    private inner class MemoryFile(val uri: String) : ImageFile<ArraySurface> {
        override val document = EditDocument(ArraySurfaces.copy(photo), "", ArraySurfaces, 1_000_000)
        override val mimeType = "image/png"
        override val canOverwrite = true
        override val losesHdr = true

        override suspend fun save(target: String?): SavedFile {
            failure?.let { throw it }
            val pixels = document.snapshot()
            written[target ?: uri] = pixels
            return SavedFile(target ?: uri, mimeType, pixels.data.size.toLong())
        }
    }

    private val session = EditSession(
        openFile = { uri, pixels ->
            failure?.let { throw it }
            held += pixels
            MemoryFile(uri)
        },
        newId = { "${++ids}" },
        now = { time },
    )

    /** Nothing in these tests waits, so the result is there at once. */
    private fun <T> run(action: suspend EditSession<ArraySurface>.() -> T): T {
        var result: Result<T>? = null
        action.startCoroutine(session, Continuation(EmptyCoroutineContext) { result = it })
        return checkNotNull(result) { "The call is waiting" }.getOrThrow()
    }

    @Test
    fun anImageIsOpenedDescribedCroppedAndSaved() {
        val opened = run { open("content://a") }
        assertEquals(DocumentInfo("1", 40, 30, "image/png", true, true, emptyList(), false), opened)
        assertEquals(opened, run { describe("1") })

        val crop = CropToRatio(1, 1)
        val cropped = DocumentInfo("1", 30, 30, "image/png", true, true, listOf(crop), true)
        assertEquals(cropped, run { apply("1", crop) })
        assertEquals(cropped, run { describe("1") })
        assertTrue("nothing is written before save", written.isEmpty())

        assertEquals(SavedFile("content://b", "image/png", 3600), run { save("1", "content://b") })
        assertEquals(setOf("content://b"), written.keys)
        assertArrayEquals(photo.read(IntRect(5, 0, 30, 30)), written.getValue("content://b").data)
        assertFalse(run { describe("1") }.hasUnsavedChanges)
        assertEquals("content://a", run { save("1") }.uri)
    }

    @Test
    fun aFailedSaveLeavesTheChangesUnsaved() {
        run { open("content://a") }
        run { apply("1", CropToRatio(1, 1)) }
        failure = EditError.NoWriteAccess()
        assertThrows(EditError.NoWriteAccess::class.java) { run { save("1") } }
        assertTrue(run { describe("1") }.hasUnsavedChanges)
    }

    @Test
    fun aCropThatChangesNothingIsNoEdit() {
        run { open("content://a") }
        val info = run { apply("1", CropToRatio(4, 3)) }
        assertEquals(emptyList<EditOperation>(), info.edits)
        assertFalse(info.hasUnsavedChanges)
    }

    @Test
    fun theRatioAndTheCentreAreChecked() {
        for (wrong in listOf(CropToRatio(0, 1), CropToRatio(1, 0), CropToRatio(101, 1), CropToRatio(1, -1))) {
            assertTrue("$wrong", wrong.validate(40, 30) is EditError.InvalidRatio)
        }
        for (wrong in listOf(CropToRatio(1, 1, centerX = 40), CropToRatio(1, 1, centerX = -1), CropToRatio(1, 1, centerY = 30))) {
            assertTrue("$wrong", wrong.validate(40, 30) is EditError.PointOutside)
        }
        assertNull(CropToRatio(100, 1, 39, 29).validate(40, 30))

        run { open("content://a") }
        assertThrows(EditError.InvalidRatio::class.java) { run { apply("1", CropToRatio(0, 1)) } }
        assertEquals(40, run { describe("1") }.width)
    }

    @Test
    fun theCropStaysInsideTheImage() {
        assertEquals(IntRect(5, 0, 30, 30), CropToRatio(1, 1).area(40, 30))
        assertEquals(IntRect(0, 0, 30, 30), CropToRatio(1, 1, centerX = 0).area(40, 30))
        assertEquals(IntRect(10, 0, 30, 30), CropToRatio(1, 1, centerX = 39, centerY = 0).area(40, 30))
        assertEquals(IntRect(0, 5, 40, 20), CropToRatio(2, 1).area(40, 30))
        assertEquals("never less than a pixel", IntRect(0, 1, 3, 1), CropToRatio(100, 1).area(3, 3))
    }

    @Test
    fun onlyTwoDocumentsAreOpenAndTheyShareTheMemory() {
        run { open("content://a") }
        run { open("content://b") }
        assertEquals(listOf(0L, 1200L), held)
        assertThrows(EditError.TooManyDocuments::class.java) { run { open("content://c") } }
    }

    @Test
    fun aDocumentClosesTenMinutesAfterItsLastCall() {
        run { open("content://a") }
        run { open("content://b") }
        time = 9 * 60_000
        run { describe("1") }
        time = 10 * 60_000
        assertThrows(EditError.UnknownDocument::class.java) { run { describe("2") } }
        assertEquals("3", run { open("content://c") }.id)
        time = 19 * 60_000 - 1
        assertEquals("1", run { describe("1") }.id)
    }

    @Test
    fun theNextCloseFollowsTheOldestCall() {
        assertNull(session.nextCloseAt())
        run { open("content://a") }
        time = 4 * 60_000
        run { open("content://b") }
        assertEquals(10 * 60_000L, session.nextCloseAt())
        time = 5 * 60_000
        run { describe("1") }
        assertEquals(14 * 60_000L, session.nextCloseAt())
        time = 14 * 60_000
        session.closeIdle()
        assertEquals(15 * 60_000L, session.nextCloseAt())
        time = 15 * 60_000
        session.closeIdle()
        assertNull(session.nextCloseAt())
    }

    @Test
    fun aFileThatDoesNotOpenTakesNoPlace() {
        failure = OutOfMemoryError()
        repeat(3) { assertThrows(EditError.OutOfMemory::class.java) { run { open("content://a") } } }
        failure = null
        assertEquals("1", run { open("content://a") }.id)
    }

    @Test
    fun aTooLargeImageNamesBothNumbers() {
        assertEquals(
            "The image has 50 million pixels. This phone can edit up to 32 million now.",
            EditError.TooLarge(50_000_000, 32_000_000).message,
        )
        assertEquals(
            "The image has 33 million pixels. This phone can edit up to 32 million now.",
            EditError.TooLarge(32_000_001, 32_000_000).message,
        )
    }
}
