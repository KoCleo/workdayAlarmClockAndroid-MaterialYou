package com.zyyme.workdayalarmclock

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.Point
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import kotlin.math.asin
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 当前物理屏幕是否属于竖向（或正方形）显示。
 * 方屏设备带导航栏时内容区高度会略小于宽度，不能只看内容区的宽高。
 */
internal fun Context.isPortraitDisplay(): Boolean {
    val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val size = Point()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
        wm.defaultDisplay.getRealSize(size)
    } else {
        wm.defaultDisplay.getSize(size)
    }
    return size.y >= size.x
}

internal enum class ScreenMode(val id: Int, val label: String) {
    SQUARE(1, "方屏模式"), ROUND(2, "圆屏模式"), FLAT(3, "平切模式");

    fun forWindow(width: Int, height: Int): ScreenMode =
        if (this == ROUND && width != height) FLAT else this

    companion object {
        private const val APP_MODE = "app_screen_mode"
        internal fun fromId(id: Int) = if (id == ROUND.id || id == FLAT.id) ROUND else SQUARE
        fun select(context: Context, mode: ScreenMode) = MeSettings.setInt(context, APP_MODE, mode.id)
        fun read(context: Context): ScreenMode = fromId(MeSettings.getInt(context, APP_MODE, SQUARE.id))
    }
}

internal class ScreenOutline(val mode: ScreenMode, val width: Int, val height: Int) {
    companion object {
        /** 301A glass approximation; recalibrate this ratio for other flat-cut devices. */
        const val FLAT_CENTER_Y_RATIO = .59f
    }
    val curved get() = mode != ScreenMode.SQUARE
    val cx = width / 2f
    val cy = height * if (mode == ScreenMode.FLAT) FLAT_CENTER_Y_RATIO else .5f
    val rx = if (mode == ScreenMode.ROUND) min(width, height) / 2f else cx
    val ry = if (mode == ScreenMode.FLAT) cy else rx
    val top get() = if (mode == ScreenMode.ROUND) cy - ry else 0f
    val bottom get() = if (mode == ScreenMode.ROUND) cy + ry else height.toFloat()

    fun halfWidth(y: Float): Float {
        if (y < top || y > bottom) return 0f
        if (!curved) return cx
        if (ry <= 0f) return 0f
        val v = (y - cy) / ry
        return rx * sqrt((1f - v * v).coerceAtLeast(0f))
    }

    fun bandWidth(top: Float, bottom: Float, margin: Int = 0): Int =
        ((min(halfWidth(top), halfWidth(bottom)) - margin) * 2f).toInt().coerceAtLeast(0)

    fun contains(x: Float, y: Float): Boolean = y in top..bottom && x in (cx - halfWidth(y))..(cx + halfWidth(y))

    /** Closest band to the preferred Y, checking both edges of the complete control. */
    fun safeTop(preferred: Int, viewHeight: Int, minWidth: Int, margin: Int, minimumTop: Int = 0): Int {
        val shapeTop = kotlin.math.ceil(top.toDouble()).toInt().coerceAtLeast(0)
        val last = (bottom.toInt() - viewHeight).coerceAtLeast(shapeTop)
        val first = minimumTop.coerceIn(shapeTop, last)
        if (!curved) return preferred.coerceIn(first, last)
        val center = (cy - viewHeight / 2f).toInt().coerceIn(first, last)
        var y = preferred.coerceIn(first, last)
        while (y != center && bandWidth(y.toFloat(), (y + viewHeight).toFloat(), margin) < minWidth) {
            y += if (y < center) 1 else -1
        }
        return y
    }

    fun path(out: Path) {
        out.reset()
        when (mode) {
            ScreenMode.SQUARE -> out.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            ScreenMode.ROUND -> out.addCircle(cx, cy, rx, Path.Direction.CW)
            ScreenMode.FLAT -> {
                if (ry <= 0f) return
                val angle = Math.toDegrees(asin(((height - cy) / ry).coerceIn(-1f, 1f).toDouble())).toFloat()
                out.arcTo(RectF(cx - rx, cy - ry, cx + rx, cy + ry), 180f - angle, 180f + 2f * angle, true)
                out.close() // The only straight edge is the physical bottom.
            }
        }
    }
}

/** Only installed once per Activity content window; dialogs and nested views remain ordinary views. */
internal class ScreenShapeLayout(context: Context) : FrameLayout(context) {
    var geometry = ScreenOutline(ScreenMode.read(context), 0, 0)
        private set
    var onOutlineChanged: ((ScreenOutline) -> Unit)? = null
    private val clip = Path()
    private val outside = Path()
    private var gestureStartedInside = false

    fun refresh() = update(windowMode(width, height), width, height)

    private fun windowMode(width: Int, height: Int): ScreenMode {
        val selected = ScreenMode.read(context)
        if (selected != ScreenMode.ROUND) return selected
        val activity = context as? Activity ?: return selected.forWindow(width, height)
        // The navigation bar may shorten the content on a square panel. Use the full
        // window to choose the contour and the content dimensions to position it.
        return when {
            Build.VERSION.SDK_INT >= 30 -> activity.windowManager.currentWindowMetrics.bounds.let {
                selected.forWindow(it.width(), it.height())
            }
            Build.VERSION.SDK_INT >= 24 && activity.isInMultiWindowMode -> selected.forWindow(width, height)
            Build.VERSION.SDK_INT >= 17 -> {
                val size = Point()
                activity.windowManager.defaultDisplay.getRealSize(size)
                selected.forWindow(size.x, size.y)
            }
            else -> selected.forWindow(width, height)
        }
    }

    private fun update(mode: ScreenMode, width: Int, height: Int) {
        if (geometry.mode == mode && geometry.width == width && geometry.height == height) return
        geometry = ScreenOutline(mode, width, height)
        geometry.path(clip)
        // Also cover SurfaceView's separate video layer, without resizing its decoder surface.
        outside.reset()
        outside.fillType = Path.FillType.EVEN_ODD
        outside.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        outside.addPath(clip)
        if (Build.VERSION.SDK_INT < 18) setLayerType(if (geometry.curved) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_NONE, null)
        invalidate()
        if (width > 0 && height > 0) postAdjustment()
    }

    private var adjustmentPosted = false
    private fun postAdjustment() {
        if (adjustmentPosted) return
        adjustmentPosted = true
        post {
            adjustmentPosted = false
            onOutlineChanged?.invoke(geometry)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        update(windowMode(w, h), w, h)
    }

    private val edgePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    override fun dispatchDraw(canvas: Canvas) {
        if (!geometry.curved) {
            super.dispatchDraw(canvas)
            return
        }
        val save = canvas.save()
        canvas.clipPath(clip)
        super.dispatchDraw(canvas)
        canvas.restoreToCount(save)
        canvas.drawPath(outside, edgePaint)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) gestureStartedInside = geometry.contains(event.x, event.y)
        if (!gestureStartedInside) return false
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) gestureStartedInside = false
        return handled
    }
}

abstract class ScreenShapeActivity : AppCompatActivity() {
    internal lateinit var screenShape: ScreenShapeLayout
        private set
    override fun setContentView(layoutResID: Int) {
        installShape { layoutInflater.inflate(layoutResID, it, false) }
    }

    override fun setContentView(view: View) = installShape { view }

    private fun installShape(content: (ScreenShapeLayout) -> View) {
        screenShape = ScreenShapeLayout(this)
        screenShape.addView(content(screenShape), FrameLayout.LayoutParams(-1, -1))
        screenShape.onOutlineChanged = { onScreenOutlineChanged() }
        super.setContentView(screenShape)
    }

    protected open fun onScreenOutlineChanged() = Unit

    override fun onStart() {
        super.onStart()
        if (::screenShape.isInitialized) screenShape.refresh()
    }
}

internal data class ClockTopControlBand(val top: Int, val hit: Int, val gap: Int, val safeInset: Int) {
    val bottom get() = top + hit
}

internal fun ScreenShapeLayout.clockTopControlBand(smallClock: Boolean = false): ClockTopControlBand {
    val compact = geometry.curved && geometry.rx * 2 < context.dp(370)
    val hit = context.dp(if (smallClock) (if (compact) 44 else 52) else
        (if (geometry.curved && geometry.width < context.dp(370)) 40 else 48))
    val gap = context.dp(8)
    val edge = context.dp(6)
    val top = geometry.safeTop(context.dp(8), hit, hit * 2 + gap, edge)
    val available = geometry.bandWidth(top.toFloat(), (top + hit).toFloat(), edge)
    val safeInset = if (geometry.curved) ((geometry.width - available) / 2).coerceAtLeast(edge) else 0
    return ClockTopControlBand(top, hit, gap, safeInset)
}

/** Place exit and stop in the two outer positions. */
internal fun ScreenShapeLayout.fitClockTopControls(left: View, right: View,
    band: ClockTopControlBand = clockTopControlBand(), cardWidth: Int? = null,
    circleInset: Int = 0, inwardOffset: Int = 0): Int {
    val (top, hit, gap, safeInset) = band
    val defaultInset = if (geometry.curved) safeInset
        else resources.getDimensionPixelSize(R.dimen.clock_corner_button_inset)
    val maxInset = ((geometry.width - hit * 2 - gap + 1) / 2).coerceAtLeast(safeInset)
    for ((index, button) in listOf(left, right).withIndex()) {
        val side = cardWidth?.let {
            ((geometry.width - it + index) / 2 - circleInset + inwardOffset).coerceIn(safeInset, maxInset)
        } ?: defaultInset
        val gravity = (if (index == 0) {
            if (cardWidth == null) Gravity.START else Gravity.LEFT
        } else {
            if (cardWidth == null) Gravity.END else Gravity.RIGHT
        }) or Gravity.TOP
        val lp = button.layoutParams as FrameLayout.LayoutParams
        if (lp.width == hit && lp.height == hit && lp.topMargin == top && lp.leftMargin == side &&
            lp.rightMargin == side && lp.gravity == gravity) continue
        lp.width = hit
        lp.height = hit
        lp.gravity = gravity
        lp.setMargins(side, top, side, 0)
        button.layoutParams = lp
    }
    return top + hit
}

internal fun ScreenOutline.fitCard(params: FrameLayout.LayoutParams, preferredTop: Int, cardHeight: Int,
    maxWidth: Int, minWidth: Int, edge: Int, minimumTop: Int = 0) {
    val y = safeTop(preferredTop, cardHeight, minWidth, edge, minimumTop)
    val available = bandWidth(y.toFloat(), (y + cardHeight).toFloat(), edge)
    params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
    params.setMargins(0, y, 0, 0)
    params.width = min(maxWidth, available).coerceAtLeast(1)
}

internal fun View.setSafePadding(left: Int, top: Int, right: Int, bottom: Int) {
    if (paddingLeft != left || paddingTop != top || paddingRight != right || paddingBottom != bottom) {
        setPadding(left, top, right, bottom)
    }
}

internal fun ScreenShapeLayout.horizontalBandInset(top: Int, height: Int, edge: Int) =
    ((geometry.width - geometry.bandWidth(top.toFloat(), (top + height).toFloat(), edge)) / 2).coerceAtLeast(0)

/** Adjusts only the visible rows; bounds and scroll positions stay owned by the original list. */
internal class ScreenViewportRows(private val host: ScreenShapeLayout, private val viewport: View,
    private val rows: ViewGroup, private val bind: (View, Int, Int) -> Unit) {
    private val location = IntArray(2)
    private val parentLocation = IntArray(2)
    private var posted = false
    fun schedule() {
        if (posted) return
        posted = true
        ViewCompat.postOnAnimation(viewport, Runnable {
            posted = false
            apply()
        })
    }
    private fun apply() {
        if (rows.width <= 0) return
        val shape = host.geometry
        host.getLocationInWindow(location)
        val screenX = location[0]
        val screenY = location[1]
        viewport.getLocationInWindow(location)
        val viewportTop = location[1] - screenY
        val viewportBottom = viewportTop + viewport.height
        rows.getLocationInWindow(parentLocation)
        val originX = parentLocation[0] - screenX
        val originY = parentLocation[1] - screenY - rows.scrollY
        val edge = host.context.dp(5)
        // ScrollView has a tall linear child. Binary search to avoid walking offscreen rows.
        var lo = 0
        var hi = rows.childCount
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (originY + rows.getChildAt(mid).bottom < viewportTop) lo = mid + 1 else hi = mid
        }
        for (i in lo until rows.childCount) {
            val row = rows.getChildAt(i)
            val top = originY + row.top
            if (top >= viewportBottom) break
            val bottom = originY + row.bottom
            val usableTop = maxOf(top, viewportTop)
            val usableBottom = minOf(bottom, viewportBottom)
            val half = shape.bandWidth(usableTop.toFloat(), usableBottom.toFloat(), edge) / 2
            val left = if (shape.curved) (shape.cx - half - originX - row.left).toInt().coerceAtLeast(0) else 0
            val right = if (shape.curved) (originX + row.right - shape.cx - half).toInt().coerceAtLeast(0) else 0
            bind(row, left, right)
        }
    }
}

/** Leave enough landing space for the last row's actions to scroll out of the curved boundary. */
internal fun ScreenShapeLayout.scrollEndPadding(rowHeight: Int, desiredWidth: Int): Int {
    val shape = geometry
    val preferred = shape.height - rowHeight - context.dp(8)
    val top = shape.safeTop(preferred, rowHeight, desiredWidth, context.dp(6))
    return (shape.height - top - rowHeight).coerceAtLeast(context.dp(8))
}

internal fun ScreenShapeLayout.fitHeader(header: View, body: View? = null,
    headerHeight: Int? = null, desiredWidth: Int? = null) {
    val shape = geometry
    if (shape.width <= 0) return
    val h = headerHeight ?: (header.height - header.paddingTop).coerceAtLeast(context.dp(40))
    val targetWidth = minOf(desiredWidth ?: minOf(shape.width * 4 / 5, context.dp(260)), shape.width - context.dp(8))
    val top = if (shape.curved) shape.safeTop(0, h, targetWidth, context.dp(4)) else 0
    // On flat-cut screens the bar starts at the window edge; only its content avoids the arc.
    val pinned = shape.mode == ScreenMode.FLAT
    val outerTop = if (pinned) 0 else top
    val innerTop = if (pinned) top else 0
    val height = h + innerTop
    val params = header.layoutParams
    if (params is ViewGroup.MarginLayoutParams && (params.topMargin != outerTop || params.height != height)) {
        params.topMargin = outerTop
        params.height = height
        header.layoutParams = params
    }
    val inset = if (shape.curved) horizontalBandInset(top, h, context.dp(4)) else 0
    header.setSafePadding(inset, innerTop, inset, 0)
    body?.let {
        val bottom = if (shape.curved) scrollEndPadding(context.dp(48), minOf(shape.width * 3 / 4, context.dp(250))) else 0
        val side = if (shape.curved) horizontalBandInset(top + h, (shape.height - top - h - bottom).coerceAtLeast(0), context.dp(3)) else 0
        it.setSafePadding(side, it.paddingTop, side, bottom)
    }
}

internal fun ScreenShapeLayout.listEndInset(rowHeight: Int): Int {
    if (!geometry.curved) return 0
    val width = minOf(geometry.width * 4 / 5, context.dp(230))
    return scrollEndPadding(rowHeight, width)
}

internal enum class TransportCardAnchor { TOP, CENTER, BOTTOM }

/** Measure the actual card (including any visible progress labels) before choosing its safe band. */
internal fun ScreenOutline.placeTransportCard(panel: android.widget.LinearLayout, play: View,
    params: FrameLayout.LayoutParams, topClearance: Int, compact: Boolean, anchor: TransportCardAnchor,
    bottomSpace: Int = 0, bottomPadding: Int? = null, large: Boolean = false) {
    val maxWidth = params.width.coerceAtLeast(1)
    val edge = panel.context.dp(5)
    panel.spaceTransportCard(play, maxWidth, compact, bottomPadding, large)
    val minWidth = minOf(maxWidth, panel.context.dp(if (large) 220 else if (compact) 152 else 172))
    panel.measure(View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    val cardHeight = panel.measuredHeight
    val preferred = when (anchor) {
        TransportCardAnchor.TOP -> topClearance
        TransportCardAnchor.CENTER -> (height - cardHeight) / 2
        TransportCardAnchor.BOTTOM -> height - cardHeight - bottomSpace
    }
    fitCard(params, preferred, cardHeight, maxWidth, minWidth, edge, minimumTop = topClearance)
    panel.spaceTransportCard(play, params.width, compact, bottomPadding, large)
}
