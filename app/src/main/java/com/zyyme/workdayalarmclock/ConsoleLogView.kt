package com.zyyme.workdayalarmclock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import kotlin.math.ceil

/**
 * 控制台日志视图。
 *
 * 低端设备上大段 textIsSelectable 的 TextView 每次 setText 都要整段布局/重绘，
 * 日志一多 onDraw 会卡好几秒。这里只保存纯文本、按宽度折行，
 * onDraw 时只绘制当前 ScrollView 可见的那几行。
 * 长按可以选中一行，再通过操作栏复制；「全选」可复制整段日志。
 */
class ConsoleLogView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        color = resolveTextColor(context, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
    }
    private val selectionPaint = Paint().apply {
        color = resolveTextColor(context, com.google.android.material.R.attr.colorPrimaryContainer, 0xFF42A5F5.toInt())
        alpha = 0x66
    }
    private val fontMetrics = paint.fontMetrics
    private val lineSpacing = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1f, resources.displayMetrics)
    private val lineHeight = ceil(fontMetrics.descent - fontMetrics.ascent).toInt() + lineSpacing.toInt()

    private var rawText = ""
    private val visualLines = ArrayList<String>()
    private val visualStarts = ArrayList<Int>()
    private val visualLengths = ArrayList<Int>()
    private var lastWidth = 0

    private var lastTouchY = 0f
    private var selectionStart = -1
    private var selectionEnd = -1
    private var actionMode: ActionMode? = null

    val logText: String
        get() = rawText

    init {
        setOnLongClickListener {
            beginSelection(lastTouchY)
            true
        }
    }

    fun setLogText(text: String) {
        if (text == rawText) return
        finishActionMode()
        rawText = text
        rebuildLines()
        requestLayout()
        invalidate()
    }

    private fun rebuildLines() {
        visualLines.clear()
        visualStarts.clear()
        visualLengths.clear()
        val text = rawText
        val maxWidth = (lastWidth - paddingLeft - paddingRight).coerceAtLeast(1).toFloat()
        var lineStart = 0
        while (true) {
            val newline = text.indexOf('\n', lineStart)
            val lineEnd = if (newline < 0) text.length else newline
            if (lineStart == lineEnd) {
                addVisualLine("", lineStart, 0)
            } else {
                var start = lineStart
                while (start < lineEnd) {
                    val count = if (lastWidth > 0) {
                        paint.breakText(text, start, lineEnd, true, maxWidth, null).coerceAtLeast(1)
                    } else {
                        lineEnd - start
                    }
                    val end = (start + count).coerceAtMost(lineEnd)
                    addVisualLine(text.substring(start, end), start, end - start)
                    start = end
                }
            }
            if (newline < 0) break
            lineStart = newline + 1
        }
    }

    private fun addVisualLine(line: String, start: Int, length: Int) {
        visualLines.add(line)
        visualStarts.add(start)
        visualLengths.add(length)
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

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) lastTouchY = event.y
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        if (visualLines.isEmpty()) return
        drawSelection(canvas)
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

    private fun drawSelection(canvas: Canvas) {
        if (selectionStart !in 0 until visualLines.size) return
        val end = selectionEnd.coerceAtLeast(selectionStart).coerceAtMost(visualLines.size - 1)
        val top = (paddingTop + selectionStart * lineHeight).toFloat()
        val bottom = (paddingTop + (end + 1) * lineHeight).toFloat()
        canvas.drawRect(paddingLeft.toFloat(), top, (width - paddingRight).toFloat(), bottom, selectionPaint)
    }

    private fun beginSelection(touchY: Float) {
        if (visualLines.isEmpty()) return
        finishActionMode()
        val line = ((touchY - paddingTop) / lineHeight).toInt().coerceIn(0, visualLines.size - 1)
        selectionStart = line
        selectionEnd = line
        invalidate()
        actionMode = startActionMode(object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(0, MENU_COPY, 0, "复制")
                menu.add(0, MENU_SELECT_ALL, 1, "全选")
                mode.title = "日志"
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                return when (item.itemId) {
                    MENU_COPY -> {
                        copySelection()
                        mode.finish()
                        true
                    }
                    MENU_SELECT_ALL -> {
                        selectAll()
                        true
                    }
                    else -> false
                }
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                if (actionMode === mode) {
                    actionMode = null
                    selectionStart = -1
                    selectionEnd = -1
                    invalidate()
                }
            }
        })
    }

    private fun selectAll() {
        if (visualLines.isEmpty()) return
        selectionStart = 0
        selectionEnd = visualLines.size - 1
        actionMode?.title = "已全选"
        invalidate()
    }

    private fun copySelection() {
        val start = selectionStart
        val end = selectionEnd
        if (start !in 0 until visualLines.size || end < start) return
        val last = end.coerceAtMost(visualLines.size - 1)
        val from = visualStarts[start].coerceIn(0, rawText.length)
        val to = (visualStarts[last] + visualLengths[last]).coerceIn(from, rawText.length)
        val text = rawText.substring(from, to)
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("日志", text))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }

    private fun finishActionMode() {
        actionMode?.finish()
        actionMode = null
        selectionStart = -1
        selectionEnd = -1
    }

    override fun onDetachedFromWindow() {
        finishActionMode()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val MENU_COPY = 1
        const val MENU_SELECT_ALL = 2

        fun resolveTextColor(context: Context, attr: Int, fallback: Int): Int {
            val value = TypedValue()
            if (!context.theme.resolveAttribute(attr, value, true)) return fallback
            return if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT &&
                value.type <= TypedValue.TYPE_LAST_COLOR_INT
            ) value.data else fallback
        }
    }
}
