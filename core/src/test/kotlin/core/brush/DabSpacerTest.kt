package core.brush

import org.junit.Assert.assertEquals
import org.junit.Test

class DabSpacerTest {
    @Test
    fun spacesDabsEvenlyAcrossSegments() {
        val s = DabSpacer { 10.0 }
        assertEquals(listOf(DabPoint(0.0, 0.0, 1.0)), s.begin(DabPoint(0.0, 0.0, 1.0)))
        assertEquals(listOf(10.0), s.to(DabPoint(15.0, 0.0, 1.0)).map { it.x })
        assertEquals(listOf(20.0, 30.0), s.to(DabPoint(32.0, 0.0, 1.0)).map { it.x })
        assertEquals(emptyList<DabPoint>(), s.to(DabPoint(32.0, 0.0, 1.0)))
        assertEquals(DabPoint(32.0, 0.0, 1.0), s.lastPoint)
    }
}
