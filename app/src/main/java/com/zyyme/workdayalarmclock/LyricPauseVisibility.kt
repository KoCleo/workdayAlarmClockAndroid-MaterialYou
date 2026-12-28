package com.zyyme.workdayalarmclock

/**
 * 暂停时间较长后收起时钟歌词，恢复播放时立即重新显示。
 *
 * 只记录「进入暂停状态」的时刻，纯状态，方便单元测试。
 */
internal class LyricPauseVisibility(
    private val hideAfterMs: Long = DEFAULT_HIDE_AFTER_MS
) {
    private var pausedAtMs = -1L

    /** 真正开始出声：清除暂停计时。 */
    @Synchronized
    fun onPlaying() {
        pausedAtMs = -1L
    }

    /** 进入暂停（或已加载但未播放）：只记录第一次进入的时刻。 */
    @Synchronized
    fun onPaused(nowMs: Long) {
        if (pausedAtMs < 0L) pausedAtMs = nowMs
    }

    /** 停止、切歌、出错：重置暂停计时。 */
    @Synchronized
    fun reset() {
        pausedAtMs = -1L
    }

    @Synchronized
    fun isHidden(nowMs: Long): Boolean {
        val pausedAt = pausedAtMs
        return pausedAt >= 0L && nowMs - pausedAt >= hideAfterMs
    }

    companion object {
        const val DEFAULT_HIDE_AFTER_MS = 30_000L
    }
}
