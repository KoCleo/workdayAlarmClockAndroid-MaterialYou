package com.zyyme.workdayalarmclock

import org.junit.Assert.*
import org.junit.Test

class ScreenOutlineTest {
    @Test fun resolvesLocalModesWithSquareFallback() {
        assertEquals(ScreenMode.SQUARE, ScreenMode.fromId(1))
        assertEquals(ScreenMode.ROUND, ScreenMode.fromId(2))
        assertEquals(ScreenMode.ROUND, ScreenMode.fromId(3))
        assertEquals(ScreenMode.ROUND, ScreenMode.ROUND.forWindow(240, 240))
        assertEquals(ScreenMode.FLAT, ScreenMode.ROUND.forWindow(240, 204))
        assertEquals(ScreenMode.SQUARE, ScreenMode.SQUARE.forWindow(240, 204))
        listOf(0, -1, 99).forEach { assertEquals(ScreenMode.SQUARE, ScreenMode.fromId(it)) }
    }
    @Test fun roundUsesShortSideInNonSquareWindow() {
        val s = ScreenOutline(ScreenMode.ROUND, 240, 204)
        assertEquals(102f, s.rx, 0f)
        assertEquals(s.rx, s.ry, 0f)
        assertFalse(s.contains(0f, 102f))
        assertTrue(s.contains(120f, 102f))
    }
    @Test fun flatHasHorizontalChordAtBottom() {
        val s = ScreenOutline(ScreenMode.FLAT, 240, 204)
        assertEquals(120.36f, s.cy, .01f)
        assertEquals(0f, s.halfWidth(0f), 0f)
        assertEquals(120f, s.halfWidth(s.cy), .01f)
        assertTrue(s.contains(100f, 204f))
        assertFalse(s.contains(5f, 204f))
        assertFalse(s.contains(120f, 205f))
    }
    @Test fun safePlacementChecksBothEdgesAndPreservesTheRequestedGap() {
        for (mode in ScreenMode.values()) {
            val s = ScreenOutline(mode, 240, 204)
            val start = s.safeTop(0, 36, 134, 5)
            val end = s.safeTop(202, 40, 156, 5)
            assertTrue(s.bandWidth(start.toFloat(), start + 36f, 5) >= 134)
            assertTrue(s.bandWidth(end.toFloat(), end + 40f, 5) >= 156)
        }
    }
}
