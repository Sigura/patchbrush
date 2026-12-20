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

    @Test
    fun pressingHarderInPlaceAddsADabAndPressingLighterDoesNot() {
        val s = DabSpacer { 10.0 }
        s.begin(DabPoint(0.0, 0.0, 0.2))
        s.to(DabPoint(15.0, 0.0, 0.2))
        assertEquals(emptyList<DabPoint>(), s.to(DabPoint(15.0, 0.0, 0.1)))
        assertEquals(listOf(DabPoint(15.0, 0.0, 0.6)), s.to(DabPoint(15.0, 0.0, 0.6)))
        assertEquals("not above the largest so far", emptyList<DabPoint>(), s.to(DabPoint(15.0, 0.0, 0.5)))
        assertEquals(emptyList<DabPoint>(), s.to(DabPoint(15.0, 0.0, 0.6)))
        assertEquals(listOf(DabPoint(15.0, 0.0, 0.9)), s.to(DabPoint(15.0, 0.0, 0.9)))
        assertEquals("goes on from the new dab", listOf(25.0, 35.0), s.to(DabPoint(36.0, 0.0, 0.2)).map { it.x })
        assertEquals("the pressure counts anew at each point", listOf(DabPoint(36.0, 0.0, 0.3)), s.to(DabPoint(36.0, 0.0, 0.3)))
    }
}
