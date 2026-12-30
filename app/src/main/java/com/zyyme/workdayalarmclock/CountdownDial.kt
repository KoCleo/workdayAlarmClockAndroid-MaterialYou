package com.zyyme.workdayalarmclock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.widget.FrameLayout
import com.google.android.material.R.attr

/** The text stays in the same view as we change from setup to a determinate timer. */
internal class CountdownDial(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val track = context.colorRole(attr.colorSecondaryContainer)
    private val primary = context.colorRole(attr.colorPrimary)
    private val bounds = RectF()
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    var active = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            invalidate()
        }
    var progress = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val diameter = minOf(w, h) * .92f
        brush.strokeWidth = diameter * .047f
        val radius = (diameter - brush.strokeWidth) / 2f
        bounds.set(w / 2f - radius, h / 2f - radius, w / 2f + radius, h / 2f + radius)
        val x = if (active) ((w - diameter * .77f) / 2).toInt() else 0
        val y = if (active) ((h - diameter * .48f) / 2).toInt() else h / 16
        setPadding(x, y, x, y)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (active) {
            brush.color = track
            canvas.drawOval(bounds, brush)
            brush.color = primary
            canvas.drawArc(bounds, -90f, progress * 360f, false, brush)
        }
        super.dispatchDraw(canvas)
    }
}
