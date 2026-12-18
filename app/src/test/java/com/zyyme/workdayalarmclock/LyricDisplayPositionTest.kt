package com.zyyme.workdayalarmclock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricDisplayPositionTest {
    private val timeline = LyricTimeline.fromLrc("[00:00]Opening\n[00:04]\n[00:25]Following line")

    @Test fun previewWinsWhileDraggingAndReleaseKeepsTargetUntilPlayerCatchesUp() {
        val display = LyricDisplayPosition(settleToleranceMs = 1000, holdTimeoutMs = 3000)
        // Dragging back into the long gap must preview the previous valid line at once.
        display.preview(15000)
        assertEquals(15000, display.resolve(actualMs = 30000, nowMs = 100))
        assertEquals("Opening", timeline.textAt(display.resolve(30000, 100)!!))

        // Release at the second line: the player still reports the old 15s position.
        display.startSeek(30000, nowMs = 200)
        val held = display.resolve(actualMs = 15400, nowMs = 400)
        assertEquals(30000, held)
        assertEquals("Following line", timeline.textAt(held!!))

        // The backend is still reporting a stale value two seconds later; the lyric stays.
        assertEquals(30000, display.resolve(actualMs = 17200, nowMs = 2200))

        // Once the backend catches up, the hold is dropped and real playback continues.
        assertEquals(30120, display.resolve(actualMs = 30120, nowMs = 2400))
        assertEquals(31000, display.resolve(actualMs = 31000, nowMs = 2600))
    }

    @Test fun releaseToIntroShowsEmptyEvenIfOldLineWasDisplayed() {
        val intro = LyricTimeline.fromLrc("[00:08]Late intro line")
        val display = LyricDisplayPosition()
        display.preview(12000)
        assertEquals("Late intro line", intro.textAt(display.resolve(12000, 0)!!))

        display.startSeek(3000, nowMs = 10)
        val held = display.resolve(actualMs = 12100, nowMs = 20)
        assertEquals(3000, held)
        assertNull(intro.textAt(held!!))
    }

    @Test fun continuousForwardBackwardDragsOnlyKeepLatestTarget() {
        val display = LyricDisplayPosition()
        for (target in listOf(40000, 30000, 1000, 15000, 30000, 15000)) {
            display.preview(target)
            assertEquals(target, display.resolve(actualMs = 2000, nowMs = 0))
        }
        display.startSeek(15000, nowMs = 100)
        assertEquals(15000, display.resolve(actualMs = 31000, nowMs = 120))
        assertEquals(15000, display.resolve(actualMs = 31000, nowMs = 2800))
    }

    @Test fun timeoutFallsBackToActualPositionWhenSeekNeverSettles() {
        val display = LyricDisplayPosition(settleToleranceMs = 1000, holdTimeoutMs = 3000)
        display.startSeek(25000, nowMs = 1000)
        assertEquals(25000, display.resolve(actualMs = 2000, nowMs = 3999))
        assertEquals(2000, display.resolve(actualMs = 2000, nowMs = 4001))
        assertEquals(5000, display.resolve(actualMs = 5000, nowMs = 4200))
    }

    @Test fun timeoutUsesPositivePositionsFromNegativeClampAndClearsOnNewTrack() {
        val display = LyricDisplayPosition()
        display.preview(-300)
        assertEquals(0, display.resolve(actualMs = 9000, nowMs = 0))
        display.startSeek(25000, nowMs = 0)
        display.clear() // new track / stop / lyrics cleared
        assertEquals(9000, display.resolve(actualMs = 9000, nowMs = 10))
        display.clearPreview()
        assertNull(display.resolve(actualMs = null, nowMs = 20))
    }

    @Test fun actualPositionNearTargetDropsHoldImmediately() {
        val display = LyricDisplayPosition(settleToleranceMs = 1000, holdTimeoutMs = 5000)
        display.startSeek(25000, nowMs = 100)
        // Paused seek on a backend that blocks until the new position is applied.
        assertEquals(25000, display.resolve(actualMs = 25000, nowMs = 120))
        assertEquals(25900, display.resolve(actualMs = 25900, nowMs = 1000))
    }
}
