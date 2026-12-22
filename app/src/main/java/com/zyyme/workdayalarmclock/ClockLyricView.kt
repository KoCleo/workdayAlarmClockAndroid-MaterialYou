package com.zyyme.workdayalarmclock

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.ViewCompat
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlin.math.roundToInt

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

    private var frame: LyricTimeline.Frame? = null
    private var sampledAt = 0L

    fun showLine(value: String, sample: LyricTimeline.Frame? = null) {
        val timed = sample?.takeIf { it.durationMs != null }
        val changedMode = (frame == null) != (timed == null)
        if (text.toString() != value) text = value
        if (changedMode) {
            stopScroll()
            position = 0
            if (timed == null && attached) post(resumeScroll)
        }
        frame = timed
        sampledAt = SystemClock.uptimeMillis()
        // Apply large jumps before the canvas is translated for drawing (especially on seek).
        if (attached && timed != null) alignLine(false)
        if (changedMode) invalidate()
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        if (attached) {
            stopScroll()
            position = 0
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
        alignLine(true)
        super.draw(canvas)
    }

    private fun alignLine(drawing: Boolean) {
        // A horizontally scrolling TextView lays out a centered line in a very wide
        // virtual canvas. Anchor to the actual line, even on the first frame after a change.
        val line = layout
        val available = width - compoundPaddingLeft - compoundPaddingRight
        if (line != null && line.lineCount > 0 && available > 0) {
            val overflow = line.getLineWidth(0) - available
            val sample = frame
            if (overflow > 0f && sample != null) {
                // Interpolate between player samples, but never run far ahead during a stall.
                val delta = if (sample.playing) SystemClock.uptimeMillis() - sampledAt else 0L
                val fraction = sample.scrollFraction(delta.coerceAtMost(350L))
                position = (overflow * fraction).roundToInt()
                if (sample.playing && delta < 350L && fraction < 1f && isShown && windowVisibility == VISIBLE) {
                    if (drawing) ViewCompat.postInvalidateOnAnimation(this) else invalidate()
                }
            }
            val offset = if (overflow <= 0f) overflow / 2f else minOf(position.toFloat(), overflow)
            val desired = (line.getLineLeft(0) + offset).roundToInt()
            if (scrollX != desired || scrollY != 0) scrollTo(desired, 0)
        }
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
        if (target != end) {
            stopScroll()
            end = target
            position = position.coerceAtMost(end)
        }
        position = position.coerceIn(0, end)
        if (frame != null || position >= end || animator?.isStarted == true) return
        val lineText = text
        val characterCount = Character.codePointCount(lineText, 0, lineText.length)
        val speed = (38f + characterCount * 1.3f).coerceIn(45f, 150f) * resources.displayMetrics.density
        animator = ValueAnimator.ofInt(position, end).apply {
            duration = ((end - position) * 1000f / speed).roundToLong().coerceAtLeast(1L)
            startDelay = if (position == 0) 400L else 0L
            interpolator = LinearInterpolator()
            addUpdateListener {
                position = (it.animatedValue as Int).coerceIn(0, end)
                invalidate()
            }
            start()
        }
    }
}
