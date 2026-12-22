package com.zyyme.workdayalarmclock

import kotlin.math.abs

/**
 * The position used by the clock lyric while the transport seek bar is dragged and while the
 * asynchronous player seek is still settling. Pure state so the edge cases can be unit tested.
 *
 * - preview: the finger is down; this position always wins so the line follows the thumb.
 * - seek target: the finger lifted; keep showing the target line until the player reports a
 *   position at the target (or the hold times out), so a stale pre-seek position from either
 *   player backend can never put the previous line back on screen.
 * - clear: a track change, stop or lyrics reset drops everything.
 */
internal class LyricDisplayPosition(
    private val settleToleranceMs: Int = 300,
    private val holdTimeoutMs: Long = 3000L
) {
    private var previewMs: Int? = null
    private var seekTargetMs: Int? = null
    private var seekDeadlineMs: Long = 0L

    @Synchronized
    fun preview(positionMs: Int) {
        previewMs = positionMs.coerceAtLeast(0)
    }

    @Synchronized
    fun clearPreview() {
        previewMs = null
    }

    @Synchronized
    fun startSeek(positionMs: Int, nowMs: Long) {
        val target = positionMs.coerceAtLeast(0)
        previewMs = null
        seekTargetMs = target
        seekDeadlineMs = nowMs + holdTimeoutMs
    }

    @Synchronized
    fun clear() {
        previewMs = null
        seekTargetMs = null
        seekDeadlineMs = 0L
    }

    @Synchronized
    fun isHolding(): Boolean = previewMs != null || seekTargetMs != null

    @Synchronized
    fun resolve(actualMs: Int?, nowMs: Long): Int? {
        previewMs?.let { return it }
        val target = seekTargetMs ?: return actualMs
        val settled = actualMs != null && abs(actualMs - target) <= settleToleranceMs
        if (settled || nowMs > seekDeadlineMs) {
            seekTargetMs = null
            return actualMs
        }
        return target
    }
}
