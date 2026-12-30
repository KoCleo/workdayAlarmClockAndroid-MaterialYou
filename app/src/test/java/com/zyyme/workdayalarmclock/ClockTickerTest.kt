package com.zyyme.workdayalarmclock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockTickerTest {
    @Test fun crossingTheBoundaryDuringRenderingDoesNotSkipASecond() {
        val due = ClockTicker.nextUptime(5000L, 12_999L, 1000L)
        // A 30 ms render has already crossed the deadline: dispatch as soon as possible.
        assertTrue(due in 5001L..5030L)
    }

    @Test fun earlyAndLateCallbacksRealignToWallTime() {
        assertEquals(3009L, ClockTicker.nextUptime(3000L, 999L, 1000L))
        assertEquals(4008L, ClockTicker.nextUptime(3000L, 1000L, 1000L))
        assertEquals(4008L, ClockTicker.nextUptime(3240L, 1240L, 1000L))
        assertEquals(7008L, ClockTicker.nextUptime(6789L, 4789L, 1000L))
    }

    @Test fun minuteFacesAndLyricsAlsoHitTheNextSecondBoundary() {
        for (interval in listOf(250L, 1000L, 60_000L)) {
            assertEquals(3018L, ClockTicker.nextUptime(3000L, 59_990L, interval))
        }
        assertEquals(3258L, ClockTicker.nextUptime(3000L, 60_000L, 250L))
        assertEquals(63_008L, ClockTicker.nextUptime(3000L, 60_000L, 60_000L))
    }
}
