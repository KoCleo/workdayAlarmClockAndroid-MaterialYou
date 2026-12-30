package com.zyyme.workdayalarmclock

import android.os.Handler
import android.os.SystemClock

/** One main-thread callback aligned to wall time, including when lyrics change the cadence. */
internal abstract class ClockTicker(private val handler: Handler) : Runnable {
    var interval = 1000L
    private var lastTime: Long? = null

    fun start() {
        stop()
        run()
    }

    fun stop() {
        handler.removeCallbacks(this)
        lastTime = null
    }

    protected abstract fun onTick(time: Long, initial: Boolean)

    final override fun run() {
        // Pair the clocks before rendering. If rendering crosses a boundary, postAtTime
        // will dispatch the overdue tick immediately instead of skipping a whole period.
        val uptime = SystemClock.uptimeMillis()
        val time = System.currentTimeMillis()
        val previous = lastTime
        if (previous == null || previous / interval != time / interval) {
            lastTime = time
            onTick(time, previous == null)
        }
        // Even an early callback needs to retry, but must not repeat a tick sound.
        if (lastTime != null) handler.postAtTime(this, nextUptime(uptime, time, interval))
    }

    companion object {
        // Allow a small margin for the different resolutions of wall time and uptime.
        private const val MARGIN_MS = 8L

        internal fun nextUptime(uptime: Long, time: Long, interval: Long): Long =
            uptime + (interval - time % interval) + MARGIN_MS
    }
}
