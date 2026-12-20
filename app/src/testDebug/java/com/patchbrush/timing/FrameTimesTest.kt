package com.patchbrush.timing

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameTimesTest {
    @Test
    fun percentilesAreTimesThatWereMeasured() {
        val times = FrameTimes()
        (20 downTo 1).forEach { times.add(it.toDouble()) }
        assertEquals(10.0, times.percentile(0.5), 0.0)
        assertEquals(19.0, times.percentile(0.95), 0.0)
        assertEquals(1.0, times.newest.last(), 0.0)
        times.clear()
        times.add(7.0)
        assertEquals(7.0, times.percentile(0.5), 0.0)
        assertEquals(1, times.count)
    }
}
