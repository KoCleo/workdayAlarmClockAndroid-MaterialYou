package com.zyyme.workdayalarmclock

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.graphics.ColorUtils
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Vector-drawn faces share the same measured screen outline as the rest of the app. */
internal class FaceClockView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val tile = RectF()
    private val digitBounds = Rect()
    private val hsv = floatArrayOf(0f, .44f, .87f)
    private val clock = Calendar.getInstance()
    private val digits = Array(60) { if (it < 10) "0$it" else it.toString() }
    private val dynamicDigits by lazy { DynamicDigits() }
    private var stackDigits = false
    private val numeralFont = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val captionFont = Typeface.create("sans-serif", Typeface.NORMAL)
    private var outline = ScreenOutline(ScreenMode.SQUARE, 0, 0)
    private var style = ClockStyle.FLIP
    private var palette = FaceOptions.palettes.first()
    var hasCover = false
        set(value) { field = value; invalidate() }
    private var showSeconds = false
    private var showDivider = true
    private var showNumbers = true
    private var cycle24 = true
    private var oled = 0
    private var hour = -1
    private var minute = -1
    private var previousHour = -1
    private var previousMinute = -1
    private var second = 0
    private var previousSecond = -1
    private var flipStart = 0L
    private var secondsFlipStart = 0L
    private var metadata = ""
    private var lyricBandTop: Int? = null
    private var format: SimpleDateFormat? = null

    fun configure(selected: ClockStyle, colors: FaceOptions.Palette) {
        style = selected
        palette = colors
        fun enabled(key: String, default: Boolean = false) = FaceOptions.enabled(context, style, key, default)
        showSeconds = enabled(FaceOptions.SECONDS)
        showDivider = enabled(FaceOptions.DIVIDER, true)
        showNumbers = enabled(FaceOptions.NUMBERS, true)
        cycle24 = style == ClockStyle.ANALOG || enabled(FaceOptions.FORMAT, true)
        oled = FaceOptions.choice(context, style, FaceOptions.OLED)
        val parts = ArrayList<String>(3)
        if (enabled(FaceOptions.DATE)) parts += "M月d日"
        if (enabled(FaceOptions.WEEKDAY)) parts += "EEEE"
        if (!cycle24 && enabled(FaceOptions.PERIOD)) parts += "a"
        format = if (parts.isEmpty() || style != ClockStyle.FLIP) null else SimpleDateFormat(parts.joinToString("   "), Locale.getDefault())
        hour = -1
        minute = -1
    }

    fun updateOutline(shape: ScreenOutline) {
        outline = shape
        // Match Material 绿荫: the lyric band can resize the digits, not rotate their layout.
        stackDigits = when (shape.mode) {
            ScreenMode.SQUARE -> shape.height > shape.width || context.isPortraitDisplay()
            ScreenMode.FLAT -> shape.height > shape.width * 1.15f
            ScreenMode.ROUND -> false
        }
        invalidate()
    }

    fun setLyricBandTop(top: Int?) {
        if (top == lyricBandTop) return
        lyricBandTop = top
        invalidate()
    }

    fun updateTime(time: Long) {
        clock.timeInMillis = time
        val nextHour = if (cycle24) clock.get(Calendar.HOUR_OF_DAY) else clock.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        val nextMinute = clock.get(Calendar.MINUTE)
        val nextSecond = clock.get(Calendar.SECOND)
        val animate = hour >= 0 && style == ClockStyle.FLIP
        val now = SystemClock.uptimeMillis()
        if (second != nextSecond) {
            previousSecond = second
            secondsFlipStart = if (animate && showSeconds) now else 0L
            second = nextSecond
        }
        if (hour != nextHour || minute != nextMinute) {
            if (style == ClockStyle.DYNAMIC) {
                val enabled = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
                dynamicDigits.setTime(nextHour, nextMinute, now, hour >= 0 && enabled)
            }
            previousHour = hour
            previousMinute = minute
            flipStart = if (animate) now else 0L
            hour = nextHour
            minute = nextMinute
            metadata = format?.format(clock.time).orEmpty()
        }
        val hourText = if (style == ClockStyle.DYNAMIC) hour.toString() else digits[hour]
        val spoken = if (showSeconds) "$hourText:${digits[minute]}:${digits[second]}" else "$hourText:${digits[minute]}"
        if (contentDescription != spoken) contentDescription = spoken
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (outline.width <= 0 || outline.height <= 0 || hour < 0) return
        if (!palette.glass && !hasCover) canvas.drawColor(palette.surface)
        val timestamp = clock.timeInMillis / 1000
        hsv[0] = (timestamp % 120) * 3f
        val accent = if (oled == 1) ColorUtils.blendARGB(palette.accent, Color.HSVToColor(hsv), .64f) else palette.accent
        if (oled == 2) drawGlints(canvas, timestamp)
        val save = canvas.save()
        if (oled != 0 && style != ClockStyle.DYNAMIC) {
            // Move the bright face by a few pixels on a slow loop to reduce static OLED wear.
            val phase = (timestamp % 720) * PI / 360
            val offset = minOf(context.dp(3).toFloat(), minOf(width, height) * .014f)
            canvas.translate((offset * sin(phase)).toFloat(), (offset * cos(phase)).toFloat())
        }
        when (style) {
            ClockStyle.DYNAMIC -> {
                if (dynamicDigits.draw(canvas, outline, lyricBandTop, accent, stackDigits, SystemClock.uptimeMillis(), palette.glass)) {
                    ViewCompat.postInvalidateOnAnimation(this)
                }
            }
            ClockStyle.FLIP -> drawFlip(canvas, accent)
            ClockStyle.ANALOG -> drawDial(canvas, accent)
            else -> Unit
        }
        canvas.restoreToCount(save)
    }

    private fun drawGlints(canvas: Canvas, time: Long) {
        for (i in 0..6) {
            val phase = ((time + i * 29) % 151) / 151f
            paint.color = ColorUtils.setAlphaComponent(if (i % 2 == 0) palette.accent else palette.muted, 45)
            canvas.drawCircle(width * (.12f + .76f * phase), height * (.20f + .10f * i), context.dp(2).toFloat(), paint)
        }
    }

    private fun isPortraitLayout(): Boolean =
        outline.height > outline.width ||
            (outline.mode == ScreenMode.SQUARE && context.isPortraitDisplay())

    private fun drawFlip(canvas: Canvas, accent: Int) {
        val w = outline.width.toFloat()
        val h = outline.height.toFloat()
        val stacked = isPortraitLayout() || h > w * 1.17f
        val shortEdge = minOf(w, h)
        val gap = (shortEdge * .04f).coerceAtLeast(context.dp(4).toFloat())
        val footer = if (metadata.isNotEmpty()) context.dp(26).toFloat() else 0f
        val insetY = h * when {
            outline.curved -> .20f
            stacked -> .03f
            else -> .10f
        }
        val bottom = lyricBandTop?.toFloat() ?: h
        val center = (bottom - footer) / 2f
        val availableHeight = bottom - 2f * insetY - footer
        val widthLimit = if (stacked) w * .83f else (w - gap - shortEdge * .09f) / 2f
        val heightLimit = if (stacked) (availableHeight - gap) / 2f else availableHeight
        val maxSide = minOf(heightLimit, widthLimit)
        if (maxSide <= 0f) return

        // The two squares must fit at both edges of the group, including on curved screens.
        val maxGroupHeight = if (stacked) 2f * maxSide + gap else maxSide
        val safeWidth = outline.bandWidth(center - maxGroupHeight / 2f,
            center + maxGroupHeight / 2f, context.dp(8)).toFloat()
        val safeSide = if (stacked) safeWidth else (safeWidth - gap) / 2f
        val side = minOf(maxSide, safeSide)
        if (side <= 0f) return
        val fullHeight = if (stacked) 2f * side + gap else side
        val rowTop = center - fullHeight / 2f
        val firstX = if (stacked) (w - side) / 2f else (w - gap - 2f * side) / 2f
        val minuteX = if (stacked) firstX else firstX + side + gap
        val minuteY = if (stacked) rowTop + side + gap else rowTop
        val now = SystemClock.uptimeMillis()
        val progress = flipProgress(now, flipStart)
        val secondsProgress = if (showSeconds) flipProgress(now, secondsFlipStart) else 1f
        val hinge = ColorUtils.blendARGB(palette.card, palette.surface, .80f)
        val hingeColor = if (oled == 1) ColorUtils.blendARGB(hinge, accent, .35f) else hinge
        drawTile(canvas, firstX, rowTop, side, hour, previousHour, progress, palette.card, hingeColor)
        drawTile(canvas, minuteX, minuteY, side, minute, previousMinute, progress, palette.card, hingeColor)
        if (showSeconds) {
            val secondsSide = side * .13f
            val inset = side * .05f
            val cornerOffset = side - secondsSide - inset
            val secondsCard = ColorUtils.blendARGB(palette.card, palette.surface, .42f)
            drawTile(canvas, minuteX + cornerOffset, minuteY + cornerOffset,
                secondsSide, second, previousSecond, secondsProgress, secondsCard, hingeColor)
        }
        if (progress < 1f || secondsProgress < 1f) ViewCompat.postInvalidateOnAnimation(this)
        if (metadata.isNotEmpty()) {
            val footerY = center + fullHeight / 2f + context.dp(18)
            val captionSize = minOf(context.dp(13).toFloat(), w * .05f)
            label(canvas, metadata, w / 2, footerY, captionSize, palette.muted, captionFont)
        }
    }

    private fun flipProgress(now: Long, start: Long): Float =
        if (start == 0L) 1f else ((now - start) / 360f).coerceIn(0f, 1f)

    private fun drawTile(canvas: Canvas, x: Float, y: Float, side: Float, value: Int, previous: Int,
        progress: Float, cardColor: Int, hingeColor: Int) {
        tile.set(x, y, x + side, y + side)
        val radius = side * .10f
        paint.color = cardColor
        canvas.drawRoundRect(tile, radius, radius, paint)
        val centerX = tile.centerX()
        val middle = tile.centerY()
        paint.typeface = numeralFont
        paint.textSize = side * .82f
        // Center the visible numerals on the hinge using a common baseline across all values.
        paint.getTextBounds("08", 0, 2, digitBounds)
        val baseline = middle - digitBounds.exactCenterY()
        paint.color = palette.ink
        canvas.drawText(digits[value], centerX, baseline, paint)
        if (previous >= 0 && previous != value && progress < 1f) {
            val top = progress < .5f
            val fold = kotlin.math.abs(cos(progress * PI)).toFloat()
            val save = canvas.save()
            path.reset()
            path.addRoundRect(tile, radius, radius, Path.Direction.CW)
            canvas.clipPath(path)
            if (top) {
                val lowerHalf = canvas.save()
                canvas.clipRect(x, middle, tile.right, tile.bottom)
                canvas.drawColor(cardColor)
                canvas.drawText(digits[previous], centerX, baseline, paint)
                canvas.restoreToCount(lowerHalf)
            }
            canvas.scale(1f, fold, centerX, middle)
            if (top) canvas.clipRect(x, y, tile.right, middle) else canvas.clipRect(x, middle, tile.right, tile.bottom)
            canvas.drawColor(ColorUtils.blendARGB(cardColor, palette.surface, .24f))
            canvas.drawText(digits[if (top) previous else value], centerX, baseline, paint)
            canvas.restoreToCount(save)
        }
        if (showDivider) {
            paint.color = hingeColor
            val halfThickness = maxOf(1f, side * .014f) / 2f
            canvas.drawRect(tile.left, middle - halfThickness, tile.right, middle + halfThickness, paint)
        }
    }

    private fun drawDial(canvas: Canvas, accent: Int) {
        val centerX = outline.cx
        val centerY = outline.height / 2f
        val shortEdge = minOf(outline.width, outline.height).toFloat()
        val numeralSize = shortEdge * if (outline.curved) .20f else .25f
        val horizontalReach = minOf(outline.width * .36f,
            outline.bandWidth(centerY - numeralSize / 2f, centerY + numeralSize / 2f, context.dp(8)) / 2f - numeralSize * .34f)
            .coerceAtLeast(0f)
        val verticalReach = outline.height * if (outline.curved) .33f else .37f
        val markerColor = ColorUtils.blendARGB(palette.surface, palette.muted, .50f)
        val numeralColor = ColorUtils.blendARGB(palette.surface, palette.muted, .90f)

        val portrait = isPortraitLayout()
        if (!outline.curved && !portrait) {
            drawSquareEdgeMarks(canvas, shortEdge, markerColor, numeralColor)
        } else {
            if (portrait && showDivider) drawPortraitMarks(canvas, shortEdge, markerColor)
            for (mark in 0 until 12) {
                val cardinal = mark % 3 == 0
                if (showNumbers && cardinal) continue
                if (!cardinal && (portrait || !showDivider)) continue
                val angle = mark * PI / 6
                val dx = sin(angle).toFloat()
                val dy = -cos(angle).toFloat()
                val y = centerY + dy * verticalReach
                val safeHalfWidth = (outline.halfWidth(y) - context.dp(9)).coerceAtLeast(0f)
                val x = centerX + (dx * horizontalReach).coerceIn(-safeHalfWidth, safeHalfWidth)
                val length = shortEdge * if (cardinal) .058f else .043f
                paint.color = if (cardinal) numeralColor else markerColor
                paint.strokeWidth = maxOf(1f, shortEdge * if (cardinal) .010f else .005f)
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(x - dx * length * .65f, y - dy * length * .65f, x, y, paint)
            }
        }
        if (showNumbers) {
            label(canvas, "12", centerX, centerY - verticalReach, numeralSize, numeralColor, numeralFont)
            label(canvas, "3", centerX + horizontalReach, centerY, numeralSize, numeralColor, numeralFont)
            val bottomNumeralY = lyricBandTop?.let { minOf(centerY + verticalReach, it - numeralSize * .52f) }
                ?: (centerY + verticalReach)
            label(canvas, "6", centerX, bottomNumeralY, numeralSize, numeralColor, numeralFont)
            label(canvas, "9", centerX - horizontalReach, centerY, numeralSize, numeralColor, numeralFont)
        }

        val hourAngle = (hour % 12 + minute / 60f) * 30f
        val minuteAngle = (minute + second / 60f) * 6f
        drawDialHand(canvas, centerX, centerY, hourAngle, shortEdge * .24f, shortEdge * .031f, palette.ink)
        drawDialHand(canvas, centerX, centerY, minuteAngle, shortEdge * .32f, shortEdge * .019f, palette.ink)
        if (showSeconds) {
            val saved = canvas.save()
            canvas.rotate(second * 6f, centerX, centerY)
            paint.color = accent
            paint.strokeWidth = maxOf(1f, shortEdge * .007f)
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(centerX, centerY + shortEdge * .081f, centerX, centerY - shortEdge * .35f, paint)
            canvas.restoreToCount(saved)
        }
        paint.color = accent
        canvas.drawCircle(centerX, centerY, shortEdge * .024f, paint)
        paint.color = palette.surface
        canvas.drawCircle(centerX, centerY, shortEdge * .010f, paint)
    }

    private fun drawSquareEdgeMarks(canvas: Canvas, shortEdge: Float, markerColor: Int, cardinalColor: Int) {
        val inset = shortEdge * .056f
        val centerX = outline.cx
        val centerY = outline.height / 2f
        val halfWidth = centerX - inset
        val halfHeight = centerY - inset
        paint.strokeCap = Paint.Cap.ROUND

        // Intersect each hour ray with a unit square, then map it onto the four screen edges.
        // This keeps two minor marks on every edge even on a wide rectangular display.
        for (mark in 0 until 12) {
            val cardinal = mark % 3 == 0
            if (if (cardinal) showNumbers else !showDivider) continue
            val angle = mark * PI / 6
            val dx = sin(angle).toFloat()
            val dy = -cos(angle).toFloat()
            val scale = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
            val offsetX = dx / scale * halfWidth
            val offsetY = dy / scale * halfHeight
            val length = shortEdge * if (cardinal) .042f else .032f
            // Use the actual screen-space ray so the line points at the pivot on rectangles too.
            val innerFactor = 1f - length / kotlin.math.hypot(offsetX, offsetY)
            paint.color = if (cardinal) cardinalColor else markerColor
            paint.strokeWidth = maxOf(1f, shortEdge * if (cardinal) .008f else .005f)
            canvas.drawLine(centerX + offsetX, centerY + offsetY,
                centerX + offsetX * innerFactor, centerY + offsetY * innerFactor, paint)
        }
    }

    private fun drawPortraitMarks(canvas: Canvas, shortEdge: Float, color: Int) {
        val inset = shortEdge * .056f
        val centerY = outline.height / 2f
        val horizontalLength = shortEdge * .14f
        paint.color = color
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = maxOf(1f, shortEdge * .003f)

        // Make every mark follow its hour ray, from the screen edge toward the hand pivot.
        for (vertical in -1..1 step 2) {
            val verticalReach = if (vertical < 0) centerY - outline.top else outline.bottom - centerY
            for (hourOffset in 1..2) {
                val angle = hourOffset * PI / 6
                val dx = sin(angle).toFloat()
                val dy = vertical * cos(angle).toFloat()
                var outer = minOf((outline.rx - inset) / dx, (verticalReach - inset) / kotlin.math.abs(dy))
                if (outline.curved) {
                    // Find the edge along the same ray so the curved outline never changes the angle.
                    var safe = 0f
                    repeat(10) {
                        val candidate = (safe + outer) * .5f
                        val y = centerY + dy * candidate
                        val edge = outline.halfWidth(y - inset).coerceAtMost(outline.halfWidth(y + inset))
                        if (candidate * dx + inset <= edge) safe = candidate else outer = candidate
                    }
                    outer = safe
                }
                if (outer <= 0f) continue
                val inner = outer - minOf(horizontalLength / dx, outer * .36f)
                for (horizontal in -1..1 step 2) {
                    canvas.drawLine(outline.cx + horizontal * dx * outer, centerY + dy * outer,
                        outline.cx + horizontal * dx * inner, centerY + dy * inner, paint)
                }
            }
        }
    }

    private fun drawDialHand(canvas: Canvas, x: Float, y: Float, angle: Float, length: Float, width: Float, color: Int) {
        val save = canvas.save()
        canvas.rotate(angle, x, y)
        path.reset()
        path.moveTo(x - width * .54f, y + length * .20f)
        path.lineTo(x - width, y - length * .45f)
        path.lineTo(x - width * .42f, y - length)
        path.lineTo(x + width * .42f, y - length)
        path.lineTo(x + width, y - length * .45f)
        path.lineTo(x + width * .54f, y + length * .20f)
        path.close()
        paint.color = color
        canvas.drawPath(path, paint)
        canvas.restoreToCount(save)
    }

    private fun label(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, font: Typeface) {
        paint.typeface = font
        paint.textSize = size
        paint.color = color
        canvas.drawText(text, x, y - (paint.ascent() + paint.descent()) / 2f, paint)
    }
}
