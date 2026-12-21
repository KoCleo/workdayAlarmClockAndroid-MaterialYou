package com.zyyme.workdayalarmclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil

/**
 * 控制台日志视图。
 *
 * 低端设备上大段 textIsSelectable 的 TextView 每次 setText 都要整段布局/重绘，
 * 日志一多 onDraw 会卡好几秒。这里只保存纯文本、按宽度折行，
 * onDraw 时只绘制当前 ScrollView 可见的那几行。
 */
class ConsoleLogView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        color = resolveTextColor(context)
    }
    private val fontMetrics = paint.fontMetrics
    private val lineSpacing = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1f, resources.displayMetrics)
    private val lineHeight = ceil(fontMetrics.descent - fontMetrics.ascent).toInt() + lineSpacing.toInt()

    private var rawText = ""
    private var visualLines: List<String> = emptyList()
    private var lastWidth = 0

    val logText: String
        get() = rawText

    fun setLogText(text: String) {
        if (text == rawText) return
        rawText = text
        rebuildLines()
        requestLayout()
        invalidate()
    }

    private fun rebuildLines() {
        if (lastWidth <= 0) {
            visualLines = rawText.split('\n')
            return
        }
        val maxWidth = (lastWidth - paddingLeft - paddingRight).coerceAtLeast(1).toFloat()
        val out = ArrayList<String>()
        for (line in rawText.split('\n')) {
            if (line.isEmpty()) {
                out.add("")
                continue
            }
            var start = 0
            while (start < line.length) {
                val count = paint.breakText(line, start, line.length, true, maxWidth, null)
                if (count <= 0) break
                out.add(line.substring(start, start + count))
                start += count
            }
        }
        visualLines = out
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != lastWidth) {
            lastWidth = w
            rebuildLines()
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val contentHeight = visualLines.size * lineHeight + paddingTop + paddingBottom
        setMeasuredDimension(width, resolveSize(contentHeight.coerceAtLeast(0), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        if (visualLines.isEmpty()) return
        val scroller = parent as? View
        val visibleTop = if (scroller != null) scroller.scrollY - top else 0
        val visibleBottom = visibleTop + (scroller?.height ?: height)
        val first = ((visibleTop - paddingTop) / lineHeight).coerceAtLeast(0)
        val last = ((visibleBottom - paddingTop) / lineHeight).coerceAtMost(visualLines.size - 1)
        if (first > last) return
        var baseline = paddingTop + first * lineHeight - fontMetrics.ascent
        for (index in first..last) {
            canvas.drawText(visualLines[index], paddingLeft.toFloat(), baseline, paint)
            baseline += lineHeight
        }
    }

    private companion object {
        fun resolveTextColor(context: Context): Int {
            val value = TypedValue()
            if (!context.theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, value, true)) {
                return Color.WHITE
            }
            return if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT &&
                value.type <= TypedValue.TYPE_LAST_COLOR_INT
            ) value.data else Color.WHITE
        }
    }
}
