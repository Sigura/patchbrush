package core.review

import core.review.Verdict.DELETE
import core.review.Verdict.KEEP
import core.review.Verdict.SKIP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReviewTest {
    private val start = Review(listOf(1, 2, 3, 4, 5))

    private fun Review.decide(vararg verdicts: Verdict) = verdicts.fold(this) { review, verdict -> review.decide(verdict) }

    @Test
    fun everyVerdictMovesToTheNextImageUntilTheEnd() {
        assertEquals(1L, start.current)
        val done = start.decide(KEEP, DELETE, SKIP, DELETE, KEEP)
        assertNull(done.current)
        assertEquals(listOf(2L, 4L), done.marked)
        assertEquals(listOf(2, 2, 1), listOf(KEEP, DELETE, SKIP).map(done::count))
        assertEquals("nothing is left to decide", done, done.decide(DELETE))
    }

    @Test
    fun goingBackShowsTheVerdictAndReplacesOnlyThatOne() {
        assertEquals("nothing before the first", start, start.back())
        val back = start.decide(DELETE, DELETE, KEEP).back().back()
        assertEquals(2L, back.current)
        assertEquals(DELETE, back.earlier)
        val changed = back.decide(KEEP)
        assertEquals(listOf(DELETE, KEEP, KEEP), changed.verdicts)
        assertEquals(3L, changed.current)
        assertEquals(5L, start.decide(KEEP, KEEP, KEEP, KEEP, KEEP).back().current)
    }

    @Test
    fun aMarkCanBeTakenBack() {
        assertEquals(listOf(3L), start.decide(DELETE, KEEP, DELETE).keep(1).marked)
    }

    @Test
    fun skippedImagesCanBeSeenAgain() {
        val again = start.decide(SKIP, KEEP, SKIP, DELETE, KEEP).repeatSkipped()
        assertEquals(1L, again.current)
        assertNull(again.earlier)
        assertEquals(listOf(4L), again.marked)
        val done = again.decide(DELETE, KEEP)
        assertNull(done.current)
        assertEquals(setOf(1L, 4L), done.marked.toSet())
    }

    @Test
    fun aSavedReviewContinuesWhereItStopped() {
        for (review in listOf(start, start.decide(KEEP, DELETE, SKIP), start.decide(KEEP, DELETE, SKIP).back(), start.decide(KEEP, KEEP, SKIP, KEEP, DELETE))) {
            assertEquals(review, Review.resume(review.save(), start.ids))
        }
        assertEquals(start, Review.resume(null, start.ids))
    }

    @Test
    fun aChangedFolderKeepsThePlace() {
        val saved = start.decide(KEEP, DELETE, SKIP).save()
        val resumed = Review.resume(saved, listOf(7, 1, 3, 4, 5))
        assertEquals(listOf(KEEP, SKIP), resumed.verdicts)
        assertEquals(7L, resumed.current)
        assertEquals(listOf<Long>(1, 3, 7, 4, 5), resumed.ids)
    }

    @Test
    fun deletedImagesLeaveTheReview() {
        val left = start.decide(DELETE, KEEP, DELETE, KEEP, KEEP).without(setOf(1))
        assertEquals(listOf(3L), left.marked)
        assertNull(left.current)
        assertEquals(Review(emptyList()), start.without(start.ids.toSet()))
    }
}
