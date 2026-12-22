package com.zyyme.workdayalarmclock

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.ceil
import kotlin.math.roundToLong

/** Scroll an overflowing lyric once, then leave its last characters visible. */
internal class ClockLyricView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {
    init {
        ellipsize = null // The theme may default to END, which truncates the scrollable line.
        setHorizontallyScrolling(true)
    }

    private var attached = false
    private var position = 0
    private var end = 0
    private var animator: ValueAnimator? = null
    private val resumeScroll = Runnable { updateScroll() }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        if (attached) {
            stopScroll()
            position = 0
            scrollTo(0, 0)
            post(resumeScroll)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateScroll()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        post(resumeScroll)
    }

    override fun onDetachedFromWindow() {
        attached = false
        stopScroll()
        super.onDetachedFromWindow()
    }

    override fun draw(canvas: Canvas) {
        // TextView 在布局/重力变化时可能把 scrollX 写成异常的大值（下一帧才恢复），
        // 导致文字整行移出可视区而闪现/若隐若现；绘制前强制回到本控件维护的滚动位置。
        val desired = if (end > 0) position.coerceIn(0, end) else 0
        if (scrollX != desired) scrollTo(desired, 0)
        super.draw(canvas)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (attached) updateVisibility()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (attached) updateVisibility()
    }

    private fun updateVisibility() {
        if (isShown && windowVisibility == View.VISIBLE) post(resumeScroll) else stopScroll()
    }

    private fun stopScroll() {
        removeCallbacks(resumeScroll)
        animator?.cancel()
        animator = null
    }

    private fun updateScroll() {
        if (!attached || !isShown || windowVisibility != View.VISIBLE) return
        val visibleWidth = width - compoundPaddingLeft - compoundPaddingRight
        if (visibleWidth <= 0) return
        val line = layout ?: return
        val target = (ceil(line.getLineWidth(0)).toInt() - visibleWidth).coerceAtLeast(0)
        val targetGravity = Gravity.CENTER_VERTICAL or if (target > 0) Gravity.LEFT else Gravity.CENTER_HORIZONTAL
        if (gravity != targetGravity) {
            gravity = targetGravity
            // Changing gravity rebuilds TextView's internal line; reset any
            // stale/huge scroll offset immediately instead of leaving the line
            // off-screen for a frame (visible as歌词若隐若现/闪现).
            position = 0
            scrollTo(0, 0)
            post(resumeScroll) // TextView may rebuild its line without another onLayout.
            return
        }
        if (target != end) {
            stopScroll()
            end = target
            position = position.coerceAtMost(end)
        }
        position = position.coerceIn(0, end)
        scrollTo(position, 0)
        if (position >= end || animator?.isStarted == true) return
        val lineText = text
        val characterCount = Character.codePointCount(lineText, 0, lineText.length)
        val speed = (38f + characterCount * 1.3f).coerceIn(45f, 150f) * resources.displayMetrics.density
        animator = ValueAnimator.ofInt(position, end).apply {
            duration = ((end - position) * 1000f / speed).roundToLong().coerceAtLeast(1L)
            startDelay = if (position == 0) 400L else 0L
            interpolator = LinearInterpolator()
            addUpdateListener {
                position = (it.animatedValue as Int).coerceIn(0, end)
                scrollTo(position, 0)
            }
            start()
        }
    }
}
