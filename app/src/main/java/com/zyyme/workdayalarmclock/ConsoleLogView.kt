package com.zyyme.workdayalarmclock

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatEditText

/**
 * 控制台日志视图。
 *
 * 文字选择/复制完全使用系统原生 EditText 的选中柄与操作菜单（复制/全选）。
 * 为解决之前大段可选 TextView 每次 setText 整段重排导致的卡顿，
 * 这里更新日志时只对发生变化的区间做 Editable.replace，不再整段 setText。
 *
 * 原生长按会按“词”选择（日志里往往整段连在一起，会被识别成一大段），
 * 这里在长按回调里先把选区设成手指按下的那一行并返回 false，
 * 随后 TextView/Editor 沿用这个选区进入原生拖选并弹出系统文字操作栏。
 */
class ConsoleLogView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatEditText(context, attrs) {

    private var rawText = ""
    private var downY = 0f

    val logText: String
        get() = rawText

    init {
        setBackgroundColor(Color.TRANSPARENT)
        setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurface, Color.WHITE))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.MONOSPACE
        setLineSpacing(
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1f, resources.displayMetrics),
            1f
        )
        setPadding(0, 0, 0, 0)
        isCursorVisible = false
        setTextIsSelectable(true)
        // 不可编辑、不弹输入法，但保留原生文字选择与复制。
        keyListener = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            showSoftInputOnFocus = false
        }
        setOnLongClickListener {
            // 先选中手指按下的那一行；返回 false 让 TextView 继续走原生长按流程，
            // Editor 检测到已有选区后不会重新按词选择，而是直接进入原生拖选。
            selectPressedLine()
            false
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            downY = event.y
        }
        return super.onTouchEvent(event)
    }

    /** 选中手指按下位置所在的那一行（界面上显示的一行，自动折行也算一行）。 */
    private fun selectPressedLine() {
        val layout = layout ?: return
        val text = text ?: return
        if (layout.lineCount <= 0 || text.isEmpty()) return
        val localY = (downY - totalPaddingTop + scrollY)
            .coerceIn(0f, (layout.height - 1).coerceAtLeast(0).toFloat())
        val line = layout.getLineForVertical(localY.toInt())
        var start = layout.getLineStart(line)
        var end = layout.getLineEnd(line)
        if (end > start && text[end - 1] == '\n') end--
        // 空行也选住换行符，保证已有选区，避免 Editor 退回按词选择
        if (end == start && start < text.length) end = start + 1
        if (end <= start) return
        setSelection(start, end)
    }

    fun setLogText(text: String) {
        if (text == rawText) return
        val old = rawText
        rawText = text
        val editable = this.text
        if (editable == null || editable.isEmpty()) {
            setText(text)
            return
        }
        var prefix = 0
        val minLen = minOf(old.length, text.length)
        while (prefix < minLen && old[prefix] == text[prefix]) prefix++
        var suffix = 0
        while (suffix < minLen - prefix && old[old.length - 1 - suffix] == text[text.length - 1 - suffix]) suffix++
        editable.replace(prefix, old.length - suffix, text.substring(prefix, text.length - suffix))
    }

    private fun resolveColor(attr: Int, fallback: Int): Int {
        val value = TypedValue()
        if (!context.theme.resolveAttribute(attr, value, true)) return fallback
        return if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT &&
            value.type <= TypedValue.TYPE_LAST_COLOR_INT
        ) value.data else fallback
    }
}
