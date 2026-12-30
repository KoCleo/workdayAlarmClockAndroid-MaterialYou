package com.zyyme.workdayalarmclock

import org.junit.Assert.assertEquals
import org.junit.Test

class CountdownPanelTest {
    @Test fun displayRoundsUpOnlyWhileTimeRemains() {
        assertEquals("0:00", CountdownPanel.formatMs(0))
        assertEquals("0:01", CountdownPanel.formatMs(1))
        assertEquals("0:30", CountdownPanel.formatMs(30_000))
        assertEquals("1:00", CountdownPanel.formatMs(59_001))
        assertEquals("59:59", CountdownPanel.formatMs(3_599_000))
        assertEquals("1:00:00", CountdownPanel.formatMs(3_599_001))
    }
}
