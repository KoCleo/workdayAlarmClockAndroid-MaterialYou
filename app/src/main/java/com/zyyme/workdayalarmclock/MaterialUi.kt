package com.zyyme.workdayalarmclock

import android.content.Context
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

internal fun Context.colorRole(attr: Int): Int {
    val value = TypedValue()
    if (!theme.resolveAttribute(attr, value, true)) return Color.TRANSPARENT
    return if (value.resourceId == 0) value.data else
        androidx.core.content.ContextCompat.getColor(this, value.resourceId)
}

internal fun Context.tonalSurface(amount: Float): Int = ColorUtils.blendARGB(
    colorRole(com.google.android.material.R.attr.colorSurface),
    colorRole(com.google.android.material.R.attr.colorPrimary), amount
)

internal fun Context.smallClockPanelColor(): Int = ColorUtils.blendARGB(
    colorRole(com.google.android.material.R.attr.colorSurface),
    colorRole(com.google.android.material.R.attr.colorSurfaceVariant), .32f
)

internal fun Context.smallClockAccent(): Int = ColorUtils.blendARGB(
    colorRole(com.google.android.material.R.attr.colorPrimary),
    colorRole(com.google.android.material.R.attr.colorSecondary), .55f
)

internal fun Context.materialShape(color: Int, radius: Int) = MaterialShapeDrawable(
    ShapeAppearanceModel.builder().setAllCornerSizes(dp(radius).toFloat()).build()
).apply { fillColor = ColorStateList.valueOf(color) }

internal fun Context.materialStateLayer(fill: Int, ink: Int, radius: Int): Drawable {
    if (Build.VERSION.SDK_INT >= 21) return RippleDrawable(
        ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(ColorUtils.setAlphaComponent(ink, 42), ColorUtils.setAlphaComponent(ink, 34), ColorUtils.setAlphaComponent(ink, 34))
        ),
        materialShape(fill, radius), materialShape(Color.WHITE, radius)
    )
    val activeColor = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(ink, 46), fill)
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), materialShape(activeColor, radius))
        addState(intArrayOf(android.R.attr.state_focused), materialShape(activeColor, radius))
        addState(intArrayOf(), materialShape(fill, radius))
    }
}

/** Settings-style row feedback: fill the row, with no inset or rounded corners. */
internal fun View.styleFullWidthListRow(ink: Int) {
    if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
    val left = paddingLeft
    val top = paddingTop
    val right = paddingRight
    val bottom = paddingBottom
    ViewCompat.setBackground(this, context.materialStateLayer(Color.TRANSPARENT, ink, 0))
    setPadding(left, top, right, bottom)
}

internal fun ImageView.styleIcon(fill: Int, ink: Int, inset: Int = 0, focusInk: Int = ink) {
    if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
    ViewCompat.setBackground(this, CircleIconBackground(fill, ink, focusInk, context.dp(inset), context.dp(2)))
    // Background padding varies between Android versions; the icon should remain centered.
    setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(10))
    ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(ink))
    isFocusable = true
}

/** A single radial coordinate system for fill, focus and ripple, even on rectangular hit targets. */
private class CircleIconBackground(private val fill: Int, private val ink: Int, private val focusInk: Int,
    private val inset: Int, private val stroke: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pressed = false
    private var focused = false
    private var drawableAlpha = 255
    private var spread = 0f
    private var opacity = 0f
    private var animator: ValueAnimator? = null

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        focused = state.contains(android.R.attr.state_focused)
        val nextPressed = state.contains(android.R.attr.state_pressed) && state.contains(android.R.attr.state_enabled)
        if (pressed != nextPressed) {
            pressed = nextPressed
            animator?.cancel()
            if (!isVisible || callback == null) {
                spread = if (pressed) 1f else 0f
                opacity = if (pressed) 1f else 0f
            } else {
                val start = if (pressed) 0f else spread
                val startOpacity = if (pressed) 1f else opacity
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = if (pressed) 160L else 140L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        val t = it.animatedValue as Float
                        spread = start + (1f - start) * t
                        opacity = if (pressed) 1f else startOpacity * (1f - t)
                        invalidateSelf()
                    }
                    start()
                }
            }
        }
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        val radius = minOf(bounds.width(), bounds.height()) / 2f - inset
        if (radius <= 0f) return
        paint.style = Paint.Style.FILL
        paint.color = fill
        paint.alpha = Color.alpha(fill) * drawableAlpha / 255
        if (paint.alpha > 0) canvas.drawCircle(x, y, radius, paint)
        if (opacity > 0f && spread > 0f) {
            paint.color = ink
            paint.alpha = (40 * opacity * drawableAlpha / 255).roundToInt()
            canvas.drawCircle(x, y, spread * radius, paint)
        }
        if (focused && radius > stroke / 2f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke.toFloat()
            paint.color = focusInk
            paint.alpha = Color.alpha(focusInk) * drawableAlpha / 255
            canvas.drawCircle(x, y, radius - stroke / 2f, paint)
        }
    }

    override fun jumpToCurrentState() {
        animator?.cancel()
        spread = if (pressed) 1f else 0f
        opacity = if (pressed) 1f else 0f
        invalidateSelf()
    }
    override fun setAlpha(alpha: Int) { drawableAlpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Suppress("DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

internal fun ImageView.enlargeTransportGlyph(padding: Int = 7) {
    val inset = context.dp(padding)
    setPadding(inset, inset, inset, inset)
    scaleType = ImageView.ScaleType.FIT_CENTER
}

/** Give the transport buttons room without narrowing their press targets on compact screens. */
internal fun LinearLayout.spaceTransportCard(play: View, cardWidth: Int, compact: Boolean = false,
    bottomPadding: Int? = null, large: Boolean = false) {
    val controls = play.parent as LinearLayout
    val desiredSide = context.dp(if (large) 72 else if (compact) 50 else 58)
    val desiredPlay = context.dp(if (large) 80 else if (compact) 56 else 64)
    val minimumGap = context.dp(if (large) 8 else 6)
    val scale = minOf(1f, cardWidth.toFloat() / (desiredSide * 2 + desiredPlay + minimumGap * 2))
    val normalSize = (desiredSide * scale).toInt().coerceAtLeast(1)
    val playSize = (desiredPlay * scale).toInt().coerceAtLeast(1)
    for (index in 0 until controls.childCount) {
        val button = controls.getChildAt(index)
        val size = if (button === play) playSize else normalSize
        button.layoutParams = button.layoutParams.apply { width = size; height = size }
    }
    val row = (controls.layoutParams as LinearLayout.LayoutParams)
    row.height = playSize
    row.topMargin = context.dp(if (large) 21 else if (compact) 10 else 17)
    controls.layoutParams = row
    val required = normalSize * 2 + playSize
    val sidePadding = ((cardWidth - required - minimumGap * 2) / 4).coerceIn(0, context.dp(if (large) 20 else 16))
    setPadding(sidePadding, context.dp(if (large) 34 else if (compact) 16 else 30), sidePadding,
        bottomPadding ?: context.dp(if (large) 40 else if (compact) 20 else 34))
    val availableGap = ((cardWidth - sidePadding * 2 - required) / 2).coerceAtLeast(0)
    // Keep the transport row slightly narrower than the seek bar.
    val gap = (availableGap - context.dp(if (large) 18 else 15))
        .coerceIn(minOf(minimumGap, availableGap), context.dp(if (large) 40 else 30))
    play.layoutParams = (play.layoutParams as LinearLayout.LayoutParams).apply {
        leftMargin = gap
        rightMargin = gap
    }
}

/** Animate the card independently so the background and touch targets stay still. */
internal fun View.revealTransportCard() {
    animate().cancel()
    alpha = 0f
    translationY = context.dp(18).toFloat()
    scaleX = .86f
    scaleY = .90f
    animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
        .setInterpolator(OvershootInterpolator(1.35f)).setDuration(360L).start()
}

internal fun View.dismissTransportCard(shiftDown: Boolean = true, onFinished: () -> Unit): ValueAnimator {
    animate().cancel()
    val fromAlpha = alpha
    val fromY = translationY
    val fromScaleX = scaleX
    val fromScaleY = scaleY
    val endY = if (shiftDown) context.dp(8).toFloat() else fromY
    return ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 160L
        interpolator = android.view.animation.AccelerateInterpolator()
        addUpdateListener {
            val t = it.animatedFraction
            alpha = fromAlpha * (1f - t)
            translationY = fromY + (endY - fromY) * t
            scaleX = fromScaleX + (.97f - fromScaleX) * t
            scaleY = fromScaleY + (.97f - fromScaleY) * t
        }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            private var canceled = false
            override fun onAnimationCancel(animation: android.animation.Animator) { canceled = true }
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (!canceled) onFinished()
            }
        })
    }
}

internal fun MeService?.mediaPanelTitle(idleTitle: String): String {
    return if (this != null && (getPlaybackDuration() > 0 || isMediaPlaying())) {
        lastEcho.ifBlank { "正在播放" }
    } else idleTitle
}

/** Material media track with a wavy played segment. SeekBar still handles gestures, focus and accessibility. */
class WaveSeekBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle) : AppCompatSeekBar(context, attrs, defStyleAttr) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    var activeColor: Int = Color.WHITE
        set(value) { field = value; invalidate() }
    var trackColor: Int = 0x70FFFFFF
        set(value) { field = value; invalidate() }

    init {
        // Keep a zero-width platform thumb: SeekBar still uses its track bounds for input mapping.
        thumb = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        progressDrawable = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
    }

    override fun onDraw(canvas: Canvas) {
        val start = paddingLeft.toFloat()
        val end = (width - paddingRight).toFloat()
        if (end <= start) return
        val y = height / 2f
        val fraction = if (max > 0) (progress / max.toFloat()).coerceIn(0f, 1f) else 0f
        val played = (end - start) * fraction
        val rtl = Build.VERSION.SDK_INT >= 17 && layoutDirection == View.LAYOUT_DIRECTION_RTL
        val origin = if (rtl) end else start
        val direction = if (rtl) -1 else 1
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(3).toFloat()
        paint.color = trackColor
        val gap = if (played > 0f) context.dp(5) else 0
        val rest = (played + gap).coerceAtMost(end - start)
        if (rest < end - start) canvas.drawLine(origin + direction * rest, y, if (rtl) start else end, y, paint)
        if (played <= 0f) return
        paint.color = activeColor
        path.reset()
        path.moveTo(origin, y)
        val wavelength = context.dp(20).coerceAtLeast(1)
        val amplitude = context.dp(3)
        var x = 1f
        while (x < played) {
            path.lineTo(origin + direction * x, y + sin(2 * PI * x / wavelength).toFloat() * amplitude)
            x += 2f
        }
        val tipY = y + sin(2 * PI * played / wavelength).toFloat() * amplitude
        path.lineTo(origin + direction * played, tipY)
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(origin + direction * played, tipY, context.dp(2).toFloat(), paint)
    }
}

internal fun dialogTitleAppearance(context: Context): Int =
    if (ScreenMode.read(context) == ScreenMode.ROUND) R.style.TextAppearance_Workday_DialogTitle_Curved
    else R.style.TextAppearance_Workday_DialogTitle

internal fun workdayDialog(context: Context): com.google.android.material.dialog.MaterialAlertDialogBuilder {
    val overlay = if (ScreenMode.read(context) == ScreenMode.ROUND) R.style.ThemeOverlay_Workday_AlertDialog_Curved else 0
    return com.google.android.material.dialog.MaterialAlertDialogBuilder(context, overlay)
}
