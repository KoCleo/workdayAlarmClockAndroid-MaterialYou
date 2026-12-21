package com.zyyme.workdayalarmclock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.ActionMode
import android.view.HapticFeedbackConstants
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import androidx.appcompat.widget.AppCompatEditText

/**
 * 控制台日志视图。
 *
 * 性能：更新日志时只对发生变化的区间做 Editable.replace，不再整段 setText。
 *
 * 复制：选区高亮由 TextView/Editor 原生绘制，复制菜单使用系统
 * 原生浮动 ActionMode（复制 / 全选），复制动作走 TextView 原生
 * onTextContextMenuItem(android.R.id.copy)。
 *
 * 注意：部分精简 ROM 缺少 ICU 中文分词词典，系统原生选中柄在计算
 * 中文词边界时会抛 MissingResourceException 崩溃（Editor$SelectionHandleView）。
 * 所以这里自行处理触摸长按并选中按下的那一行，直接启动原生的浮动 ActionMode，
 * 不再走会创建选中柄的 Editor.performLongClick 流程。
 */
class ConsoleLogView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatEditText(context, attrs) {

    private var rawText = ""
    private var downX = 0f
    private var downY = 0f
    private var actionMode: ActionMode? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    val logText: String
        get() = rawText

    private val longPressRunnable = Runnable { performLongPress() }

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
        // 不可编辑、不弹输入法，但保留原生文字绘制与选区高亮。
        keyListener = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            showSoftInputOnFocus = false
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 已弹出复制菜单/有选区时，再次触摸（短按或开始滑动）先取消选中与菜单
                if (actionMode != null || selectionStart != selectionEnd) {
                    cancelCopySelection()
                }
                downX = event.x
                downY = event.y
                removeCallbacks(longPressRunnable)
                postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (dx * dx + dy * dy > touchSlop * touchSlop) {
                    removeCallbacks(longPressRunnable)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                return true
            }
        }
        return true
    }

    override fun performLongClick(): Boolean {
        performLongPress()
        return true
    }

    private fun performLongPress() {
        if (!isAttachedToWindow) return
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (!selectPressedLine()) return
        startCopyActionMode()
    }

    /** 选中手指按下位置所在的那一行（界面上显示的一行，自动折行也算一行）。 */
    private fun selectPressedLine(): Boolean {
        val layout = layout ?: return false
        val text = text ?: return false
        if (layout.lineCount <= 0 || text.isEmpty()) return false
        val localY = (downY - totalPaddingTop + scrollY)
            .coerceIn(0f, (layout.height - 1).coerceAtLeast(0).toFloat())
        val line = layout.getLineForVertical(localY.toInt())
        var start = layout.getLineStart(line)
        var end = layout.getLineEnd(line)
        if (end > start && text[end - 1] == '\n') end--
        // 空行也选住换行符，保证有选区。
        if (end == start && start < text.length) end = start + 1
        if (end <= start) return false
        requestFocus()
        setSelection(start, end)
        return true
    }

    private fun startCopyActionMode() {
        val previous = actionMode
        actionMode = null
        previous?.finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            actionMode = startActionMode(object : ActionMode.Callback2() {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean =
                    populateCopyMenu(mode, menu)

                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean =
                    handleCopyAction(mode, item)

                override fun onDestroyActionMode(mode: ActionMode) = handleCopyModeDestroyed(mode)

                override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                    fillContentRect(outRect)
                }
            }, ActionMode.TYPE_FLOATING)
        } else {
            actionMode = startActionMode(object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean =
                    populateCopyMenu(mode, menu)

                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean =
                    handleCopyAction(mode, item)

                override fun onDestroyActionMode(mode: ActionMode) = handleCopyModeDestroyed(mode)
            })
        }
    }

    private fun populateCopyMenu(mode: ActionMode, menu: Menu): Boolean {
        menu.add(Menu.NONE, android.R.id.copy, 0, android.R.string.copy)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(Menu.NONE, android.R.id.selectAll, 1, android.R.string.selectAll)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        mode.title = null
        mode.subtitle = null
        mode.titleOptionalHint = true
        return true
    }

    private fun handleCopyAction(mode: ActionMode, item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.copy -> {
                val start = selectionStart
                val end = selectionEnd
                if (start < 0 || end < 0 || start == end) {
                    false
                } else {
                    val text = text
                    if (!isFocused) requestFocus()
                    val copied = if (isFocused && text != null) {
                        onTextContextMenuItem(android.R.id.copy)
                    } else {
                        // 极端情况下视图拿不到焦点时，仍复制当前选区，避免原生复制退化为整段文本
                        if (text == null) false else {
                            val from = minOf(start, end).coerceIn(0, text.length)
                            val to = maxOf(start, end).coerceIn(from, text.length)
                            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            manager.setPrimaryClip(ClipData.newPlainText(null, text.subSequence(from, to)))
                            true
                        }
                    }
                    if (copied) {
                        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                    }
                    mode.finish()
                    copied
                }
            }
            android.R.id.selectAll -> {
                val text = text
                if (text == null || text.isEmpty()) {
                    false
                } else {
                    if (!isFocused) requestFocus()
                    setSelection(0, text.length)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) mode.invalidateContentRect()
                    true
                }
            }
            else -> false
        }
    }

    private fun handleCopyModeDestroyed(mode: ActionMode) {
        if (actionMode !== mode) return
        actionMode = null
        collapseSelection()
    }

    /** 取消复制菜单并清除选区（短按日志或点击控制台其他区域时调用）。 */
    fun cancelCopySelection() {
        val mode = actionMode
        actionMode = null
        mode?.finish()
        collapseSelection()
    }

    private fun collapseSelection() {
        val text = text ?: return
        if (selectionStart != selectionEnd) {
            val end = selectionEnd.coerceIn(0, text.length)
            setSelection(end)
            invalidate()
        }
    }

    private fun fillContentRect(outRect: Rect) {
        val layout = layout ?: return
        val text = text ?: return
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        if (start < 0 || end <= start || end > text.length) return
        val path = Path()
        layout.getSelectionPath(start, end, path)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        val xOffset = compoundPaddingLeft - scrollX
        val yOffset = extendedPaddingTop - scrollY
        outRect.set(
            (bounds.left + xOffset).toInt(),
            (bounds.top + yOffset).toInt(),
            (bounds.right + xOffset).toInt(),
            (bounds.bottom + yOffset).toInt()
        )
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

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        actionMode?.finish()
        actionMode = null
        super.onDetachedFromWindow()
    }

    private fun resolveColor(attr: Int, fallback: Int): Int {
        val value = TypedValue()
        if (!context.theme.resolveAttribute(attr, value, true)) return fallback
        return if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT &&
            value.type <= TypedValue.TYPE_LAST_COLOR_INT
        ) value.data else fallback
    }
}
