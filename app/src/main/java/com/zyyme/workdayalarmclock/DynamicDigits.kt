package com.zyyme.workdayalarmclock

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.os.Build
import androidx.core.graphics.PathParser

/** Proportional, overlapping figures. All outlines share a 380-unit cap height. */
internal class DynamicDigits {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val widths = floatArrayOf(287f, 179f, 268f, 270f, 292f, 270f, 285f, 253f, 281f, 285f)
    private val glyphs = arrayOf(
        outline("""M150 1 C241 1 290 66 287 187 C284 308 232 378 137 378
            C44 378 -3 307 0 188 C4 68 56 1 150 1 Z
            M148 72 C104 72 91 117 88 188 C86 260 98 307 139 307
            C181 307 197 265 199 188 C201 114 189 72 148 72 Z"""),
        outline("""M19 51 L78 15 C93 6 103 3 121 3 C162 3 181 22 179 57
            L160 336 C158 365 142 380 115 380 C85 380 69 361 71 332
            L88 88 L53 110 C32 123 10 115 3 98 C-4 82 2 61 19 51 Z"""),
        outline("""M15 91 C25 39 78 1 143 1 C220 1 268 42 268 107
            C268 155 241 189 185 232 L94 303 L230 300 C254 300 267 314 267 336
            C267 358 252 373 228 373 L49 376 C17 376 0 358 0 331
            C0 308 11 289 35 269 L146 174 C172 152 181 134 181 113
            C181 87 163 70 137 70 C112 70 98 83 86 106 C75 126 58 133 38 127
            C21 122 12 108 15 91 Z"""),
        outline("""M8 65 C24 25 72 1 130 1 C206 1 253 37 253 99
            C253 134 236 161 204 178 C247 192 270 224 270 268
            C270 337 215 378 130 378 C65 378 19 351 3 308
            C-6 284 5 260 27 254 C47 248 63 257 77 275
            C93 297 105 307 131 307 C161 307 180 290 180 262
            C180 232 161 216 121 218 C94 220 80 209 80 185
            C80 165 94 153 119 153 C152 153 168 137 168 111
            C168 84 153 69 127 69 C103 69 89 81 77 104
            C65 127 49 134 27 128 C6 122 -5 95 8 65 Z"""),
        outline("""M165 22 C178 6 195 1 217 1 C249 1 267 19 265 54
            L255 224 C280 224 292 236 292 258 C292 280 277 293 252 294
            L250 335 C248 362 232 378 205 378 C178 378 163 361 165 334
            L167 295 L46 297 C16 297 0 281 0 254 C0 237 5 223 18 206 Z
            M178 107 L90 226 L171 225 Z"""),
        outline("""M36 44 C38 17 54 5 80 5 L224 3 C249 3 262 16 262 38
            C262 60 247 74 223 74 L106 76 L97 145 C113 134 134 128 158 128
            C224 128 270 176 270 246 C270 327 213 378 129 378
            C67 378 16 354 3 311 C-6 284 8 261 34 258 C53 255 66 262 81 281
            C95 300 108 309 130 309 C162 309 182 286 182 251
            C182 215 162 194 132 194 C113 194 102 200 87 211
            C74 221 60 225 44 222 C21 217 15 200 18 178 Z"""),
        outline("""M84 176 C103 145 134 128 179 128 C240 128 285 176 285 246
            C285 325 228 378 148 378 C53 378 0 303 0 171
            C0 60 55 0 147 0 C200 0 249 28 255 66
            C259 91 244 108 220 108 C203 108 192 101 178 88
            C166 77 156 71 140 71 C100 71 83 106 84 176 Z
            M151 194 C121 194 102 216 102 249 C102 284 122 308 151 308
            C181 308 200 286 200 252 C200 217 181 194 151 194 Z"""),
        outline("""M37 5 L199 2 C233 2 253 21 253 51 C253 70 247 86 237 109
            L132 346 C123 369 109 376 90 376 C57 376 40 351 55 317
            L163 75 L36 77 C12 77 0 63 0 40 C0 19 13 5 37 5 Z"""),
        outline("""M139 378 C54 378 0 338 0 272 C0 228 25 195 64 180
            C34 164 18 139 18 104 C18 41 70 1 147 1 C223 1 270 39 270 98
            C270 133 253 160 220 177 C261 192 281 224 281 265
            C281 334 223 378 139 378 Z
            M145 65 C118 65 99 83 99 109 C99 135 116 152 143 152
            C169 152 187 134 187 108 C187 82 171 65 145 65 Z
            M142 214 C111 214 89 234 89 263 C89 293 109 311 140 311
            C171 311 193 291 193 262 C193 233 173 214 142 214 Z"""),
        Path()
    ).also { it[6].transform(Matrix().apply { setRotate(180f, 142.5f, 189f) }, it[9]) }

    private fun outline(data: String) = PathParser.createPathFromPathData(data)!!.apply {
        fillType = Path.FillType.EVEN_ODD
    }

    private val topDot = LinearGradient(-46f, 0f, 46f, 0f,
        intArrayOf(0xFFC7C7C9.toInt(), 0xFFBFBFC1.toInt(), 0xFFC4D9F0.toInt()), null, Shader.TileMode.CLAMP)
    private val bottomDot = LinearGradient(-46f, -9f, 46f, 9f,
        intArrayOf(0xFFD5E7FC.toInt(), 0xFFCBCBCF.toInt(), 0xFFC7D8ED.toInt()), null, Shader.TileMode.CLAMP)
    private val screenBlend = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val hsv = FloatArray(3)

    private fun advance(value: Int): Float {
        val first = value / 10
        val overlap = when {
            first == 1 -> 49f
            value % 10 == 1 -> 40f
            first == 2 -> 36f
            else -> 44f
        }
        return widths[first] - overlap
    }

    private fun pairWidth(value: Int) = advance(value) + widths[value % 10]

    fun draw(canvas: Canvas, shape: ScreenOutline, lyricsTop: Int?, hour: Int, minute: Int, accent: Int) {
        val bottom = minOf(shape.bottom, lyricsTop?.toFloat() ?: shape.bottom)
        val height = bottom - shape.top
        if (height <= 0f) return
        val w = pairWidth(hour)
        val m = pairWidth(minute)
        val stacked = !shape.curved && height > shape.width * 1.12f
        val width = if (stacked) maxOf(w, m) else w + 12f + m
        val cap = if (stacked) 790f else 380f
        val center = shape.top + height / 2f
        val limit = if (shape.curved) .5f else if (stacked) .82f else .682f
        val band = minOf(height * limit, shape.width * .92f * cap / width)
        val safeWidth = shape.bandWidth(center - band / 2, center + band / 2) * .96f
        val scale = minOf(band / cap, safeWidth / width)
        if (scale <= 0f) return
        canvas.save()
        // Slight optical correction for the slant of the single-line figures.
        val shift = if (stacked) 0f else 2.5f * scale
        canvas.translate(shape.cx - width * scale / 2 + shift, center - cap * scale / 2)
        canvas.scale(scale, scale)
        Color.colorToHSV(accent, hsv)
        val hue = hsv[0]
        val saturation = hsv[1]
        val brightness = hsv[2]
        hsv[0] = (hue + 3.5f) % 360f
        hsv[1] = (saturation + .215f).coerceAtMost(1f)
        hsv[2] *= .778f
        val dark = Color.HSVToColor(hsv)
        hsv[0] = (hue + 349.6f) % 360f
        hsv[1] = saturation * .954f
        hsv[2] = (brightness + .051f).coerceAtMost(1f)
        val highlight = Color.HSVToColor(hsv)
        pair(canvas, hour, if (stacked) (width - w) / 2 else 0f, 0f, dark, accent, highlight)
        pair(canvas, minute, if (stacked) (width - m) / 2 else w + 12f,
            if (stacked) 410f else 0f, dark, accent, highlight)
        if (stacked) {
            dot(canvas, width / 2 - 74f, 395f, topDot)
            dot(canvas, width / 2 + 74f, 395f, bottomDot)
        } else {
            dot(canvas, w + 1.5f, 103f, topDot)
            dot(canvas, w + 7.5f, 276f, bottomDot)
        }
        canvas.restore()
    }

    private fun pair(canvas: Canvas, value: Int, x: Float, y: Float, dark: Int, light: Int, highlight: Int) {
        val first = glyphs[value / 10]
        val second = glyphs[value % 10]
        val dx = advance(value)
        canvas.save()
        canvas.translate(x, y)
        paint.color = dark
        canvas.drawPath(first, paint)
        canvas.translate(dx, 0f)
        paint.color = light
        if (Build.VERSION.SDK_INT < 18) paint.xfermode = screenBlend
        canvas.drawPath(second, paint)
        paint.xfermode = null
        // Clip instead of Path.op: older Android renderers may invert the counters.
        if (Build.VERSION.SDK_INT >= 18) {
            canvas.translate(-dx, 0f)
            canvas.clipPath(first)
            canvas.translate(dx, 0f)
            paint.color = highlight
            canvas.drawPath(second, paint)
        }
        canvas.restore()
    }

    private fun dot(canvas: Canvas, x: Float, y: Float, gradient: Shader) {
        canvas.save()
        canvas.translate(x, y)
        paint.shader = gradient
        canvas.drawCircle(0f, 0f, 46f, paint)
        paint.shader = null
        canvas.restore()
    }
}
