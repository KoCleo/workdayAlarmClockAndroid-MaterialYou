package com.zyyme.workdayalarmclock

import android.content.Context
import android.graphics.Color
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import com.google.android.material.R.attr
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import java.util.Locale

/**
 * 倒计时面板（view_countdown_panel）的共用控制器：
 * Desk 和 Clock 的浮窗都用它绑同一套按钮和显示逻辑，只管状态刷新，不管浮窗显隐。
 */
class CountdownPanel(
    private val context: Context,
    private val root: View,
    private val onDismiss: () -> Unit
) {
    private val titleView = root.findViewById<TextView>(R.id.countdown_title)
    private val header = root.findViewById<View>(R.id.countdown_header)
    private val close = root.findViewById<View>(R.id.countdown_close)
    private val dial = root.findViewById<CountdownDial>(R.id.countdown_dial)
    private val timeView = root.findViewById<TextView>(R.id.countdown_time)
    private val addRow = root.findViewById<View>(R.id.countdown_add_row)
    private val startRow = root.findViewById<View>(R.id.countdown_start_row)
    private val clearButton = root.findViewById<TextView>(R.id.countdown_clear)
    private val startButton = root.findViewById<TextView>(R.id.countdown_start)
    private val controlRow = root.findViewById<View>(R.id.countdown_control_row)
    private val pauseButton = root.findViewById<TextView>(R.id.countdown_pause)
    private val stopButton = root.findViewById<TextView>(R.id.countdown_stop)
    private val okRow = root.findViewById<View>(R.id.countdown_ok_row)
    private val okButton = root.findViewById<TextView>(R.id.countdown_ok)

    private val handler = Handler(Looper.getMainLooper())
    private var attached = false
    private val ticker = object : Runnable {
        override fun run() {
            if (!attached || CountdownStore.state != CountdownStore.STATE_RUNNING) return
            renderTime()
            handler.postDelayed(this, TICK_INTERVAL_MS)
        }
    }

    init {
        val secondary = context.colorRole(attr.colorSecondaryContainer)
        val onSecondary = context.colorRole(attr.colorOnSecondaryContainer)
        val primary = context.colorRole(attr.colorPrimary)
        fun button(view: TextView, fill: Int, ink: Int, radius: Int) {
            ViewCompat.setBackground(view, context.materialStateLayer(fill, ink, radius))
            view.setTextColor(ink)
        }
        for (view in listOf(startButton, pauseButton, okButton)) {
            button(view, primary, context.colorRole(attr.colorOnPrimary), 32)
        }
        for (view in listOf(clearButton, stopButton)) button(view, secondary, onSecondary, 32)
        ViewCompat.setBackground(close, context.materialStateLayer(Color.TRANSPARENT, primary, 24))
        titleView.setOnClickListener { onDismiss() }
        close.setOnClickListener { onDismiss() }
        val amounts = listOf(R.id.countdown_add_0_5 to .5f, R.id.countdown_add_1 to 1f,
            R.id.countdown_add_2 to 2f, R.id.countdown_add_3 to 3f,
            R.id.countdown_add_5 to 5f, R.id.countdown_add_10 to 10f)
        for ((id, minutes) in amounts) {
            val preset = addRow.findViewById<TextView>(id)
            button(preset, context.tonalSurface(.13f), context.colorRole(attr.colorOnSurface), 16)
            preset.contentDescription = if (minutes < 1) "增加30秒" else "增加${minutes.toInt()}分钟"
            preset.setOnClickListener { CountdownStore.addMinutes(context, minutes) }
        }
        clearButton.setOnClickListener { CountdownStore.clear(context) }
        startButton.setOnClickListener { CountdownStore.start(context) }
        pauseButton.setOnClickListener {
            when (CountdownStore.state) {
                CountdownStore.STATE_RUNNING -> CountdownStore.pause(context)
                CountdownStore.STATE_PAUSED -> CountdownStore.resume(context)
            }
        }
        stopButton.setOnClickListener { CountdownStore.stop(context) }
        okButton.setOnClickListener {
            CountdownStore.reset(context)
            onDismiss()
        }
    }

    /** Keep 48dp targets on phones, scale the same controls for short and circular displays. */
    fun fit(width: Int, height: Int, round: Boolean) {
        val side = (width * if (round) .105f else .055f).toInt()
        val top = (height * if (round) .065f else .025f).toInt()
        val bottom = (height * if (round) .12f else .065f).toInt()
        root.setPadding(side, top, side, bottom)
        val unit = minOf(context.dp(48), (height - top - bottom) * 16 / 100)
        val inset = if (round) width / 12 else 0
        header.layoutParams = header.layoutParams.apply { this.height = unit }
        header.setPadding(inset, 0, inset, 0)
        close.layoutParams = close.layoutParams.apply { this.width = unit }
        titleView.setPadding(unit, 0, unit, 0)
        addRow.layoutParams = addRow.layoutParams.apply { this.height = 2 * unit + context.dp(6) }
        for (row in listOf(startRow, controlRow, okRow)) {
            row.layoutParams = (row.layoutParams as LinearLayout.LayoutParams).apply {
                this.height = unit + unit / 12
                topMargin = unit / 4
                leftMargin = inset
                rightMargin = inset
            }
        }
    }

    /** 浮窗显示出来时调用：立刻按当前状态刷一遍，运行中就开着秒表 */
    fun attach() {
        attached = true
        render()
    }

    /** 浮窗收起时调用：停掉刷新 */
    fun detach() {
        attached = false
        handler.removeCallbacks(ticker)
    }

    /** 状态变化时整体刷新按钮显隐和文字 */
    fun render() {
        val state = CountdownStore.state
        val idle = state == CountdownStore.STATE_IDLE
        val runningOrPaused = state == CountdownStore.STATE_RUNNING || state == CountdownStore.STATE_PAUSED
        setVisible(addRow, idle)
        setVisible(startRow, idle)
        setVisible(controlRow, runningOrPaused)
        setVisible(okRow, state == CountdownStore.STATE_FINISHED)
        titleView.text = when (state) {
            CountdownStore.STATE_PAUSED -> "已暂停"
            CountdownStore.STATE_RUNNING -> "倒计时中"
            CountdownStore.STATE_FINISHED -> "倒计时结束"
            else -> "倒计时"
        }
        dial.active = runningOrPaused
        timeView.maxLines = if (state == CountdownStore.STATE_FINISHED) 5 else 1
        pauseButton.text = if (state == CountdownStore.STATE_PAUSED) "继续" else "暂停"
        renderTime()
        handler.removeCallbacks(ticker)
        if (attached && state == CountdownStore.STATE_RUNNING) {
            handler.postDelayed(ticker, TICK_INTERVAL_MS)
        }
    }

    private fun renderTime() {
        val state = CountdownStore.state
        if (state == CountdownStore.STATE_FINISHED) {
            // 小智设了提醒文字就顶替"时间到"，显示在原来显示倒计时时间的位置
            timeView.text = CountdownStore.reminderText.ifEmpty { "时间到" }
            return
        }
        val ms = CountdownStore.currentMs()
        if (dial.active) dial.progress = ms.toFloat() / CountdownStore.totalMs.coerceAtLeast(1L)
        val formatted = formatMs(ms)
        if (timeView.text.toString() != formatted) timeView.text = formatted
        if (state == CountdownStore.STATE_IDLE) {
            // 时间是 0:00 时"清除"和"开始"都没有意义，置灰
            val usable = ms > 0L
            clearButton.isEnabled = usable
            clearButton.alpha = if (usable) 1f else 0.4f
            startButton.isEnabled = usable
            startButton.alpha = if (usable) 1f else 0.4f
        }
    }

    private fun setVisible(view: View, visible: Boolean) {
        val target = if (visible) View.VISIBLE else View.GONE
        if (view.visibility != target) view.visibility = target
    }

    companion object {
        private const val TICK_INTERVAL_MS = 200L

        /** 毫秒 -> 显示文字：0 显示 "0:00"；1 小时内 "M:SS"；超过 1 小时 "H:MM:SS"（秒向上取整） */
        fun formatMs(ms: Long): String {
            if (ms <= 0L) return "0:00"
            val totalSec = (ms + 999L) / 1000L
            val hours = totalSec / 3600L
            val minutes = (totalSec % 3600L) / 60L
            val seconds = totalSec % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%d:%02d", minutes, seconds)
            }
        }
    }
}
