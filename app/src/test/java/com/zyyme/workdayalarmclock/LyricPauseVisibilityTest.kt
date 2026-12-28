package com.zyyme.workdayalarmclock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricPauseVisibilityTest {
    @Test fun hiddenOnlyAfterPauseTimeout() {
        val visibility = LyricPauseVisibility()
        visibility.onPaused(nowMs = 1_000)
        assertFalse(visibility.isHidden(nowMs = 30_999))
        assertTrue(visibility.isHidden(nowMs = 31_000))
        assertTrue(visibility.isHidden(nowMs = 90_000))
    }

    @Test fun resumeShowsImmediatelyAndPauseTimerRestarts() {
        val visibility = LyricPauseVisibility()
        visibility.onPaused(nowMs = 0)
        assertTrue(visibility.isHidden(nowMs = 30_000))

        visibility.onPlaying()
        assertFalse(visibility.isHidden(nowMs = 30_000))

        visibility.onPaused(nowMs = 50_000)
        assertFalse(visibility.isHidden(nowMs = 79_999))
        assertTrue(visibility.isHidden(nowMs = 80_000))
    }

    @Test fun repeatedPauseUpdatesDoNotRestartTimer() {
        val visibility = LyricPauseVisibility()
        visibility.onPaused(nowMs = 10_000)
        visibility.onPaused(nowMs = 25_000)
        assertTrue(visibility.isHidden(nowMs = 40_000))
    }

    @Test fun resetClearsPauseState() {
        val visibility = LyricPauseVisibility()
        visibility.onPaused(nowMs = 1_000)
        visibility.reset()
        assertFalse(visibility.isHidden(nowMs = 100_000))
    }

    @Test fun neverPausedIsVisible() {
        val visibility = LyricPauseVisibility()
        assertFalse(visibility.isHidden(nowMs = 100_000))
    }
}
