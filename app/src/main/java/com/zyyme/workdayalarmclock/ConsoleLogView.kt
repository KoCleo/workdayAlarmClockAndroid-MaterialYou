package com.zyyme.workdayalarmclock

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import androidx.appcompat.widget.AppCompatEditText

/**
 * 控制台日志视图。
 *
 * 文字选择/复制完全使用系统原生 EditText 的选中柄与操作菜单（复制/全选）。
 * 为解决之前大段可选 TextView 每次 setText 整段重排导致的卡顿，
 * 这里更新日志时只对发生变化的区间做 Editable.replace，不再整段 setText。
 */
class ConsoleLogView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatEditText(context, attrs) {

    private var rawText = ""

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
