package com.zyyme.workdayalarmclock

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.ceil

/** Upstream 63.3 glass, baked once per glyph rather than drawing 30 strokes per frame. */
internal class GlassDigits(
    private val glyphs: Array<Path>, private val widths: FloatArray, private val slants: FloatArray
) {
    private companion object {
        // 液态玻璃内外发光晕边：30 层线性过渡
        const val GLASS_HALO_LAYERS = 30
        const val GLASS_HALO_OUTER = 16f
        const val GLASS_HALO_INNER = 5f
        const val GLASS_HALO_ALPHA_OUTER = 1f
        const val GLASS_HALO_ALPHA_INNER = 5f
        // 玻璃字形预渲染位图：1 设计单位 = 1.5 像素，四周留出晕边余量
        const val GLASS_BAKE_SCALE = 1.5f
        const val GLASS_PAD = 20f
        const val GLASS_DOT_RADIUS = 46f
    }

    // 液态玻璃：白色半透明渐变填充 + 细密柔光晕边 + 边缘高光（无真实背景模糊）
    private val glassFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = LinearGradient(0f, -190f, 0f, 190f,
            intArrayOf(0x99FFFFFF.toInt(), 0x4DFFFFFF, 0x24FFFFFF),
            floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
    }
    private val glassRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.7f
        strokeJoin = Paint.Join.ROUND
        shader = LinearGradient(0f, -190f, 0f, 190f,
            intArrayOf(0xF2FFFFFF.toInt(), 0x66FFFFFF, 0xBFFFFFFF.toInt()),
            floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
    }
    private val glassHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val glassTopDot = LinearGradient(-46f, 0f, 46f, 0f,
        intArrayOf(0xB3FFFFFF.toInt(), 0x59FFFFFF, 0x80FFFFFF.toInt()), null, Shader.TileMode.CLAMP)
    private val glassBottomDot = LinearGradient(-46f, -9f, 46f, 9f,
        intArrayOf(0x99FFFFFF.toInt(), 0x59FFFFFF, 0x80FFFFFF.toInt()), null, Shader.TileMode.CLAMP)
    private val glassDotRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.5f
        color = 0xCCFFFFFF.toInt()
    }
    // 玻璃效果首次使用时烘焙成位图，之后每帧只做位图叠加
    private val glyphBitmaps = arrayOfNulls<Bitmap>(10)
    private val dotBitmaps = arrayOfNulls<Bitmap>(2)
    private val glassMatrix = Matrix()
    private val glassBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun bake(path: Path, halfWidth: Float, halfHeight: Float, fill: Paint, rim: Paint): Bitmap {
        val scale = GLASS_BAKE_SCALE
        val bitmap = Bitmap.createBitmap(
            ceil((halfWidth + GLASS_PAD) * 2 * scale).toInt(),
            ceil((halfHeight + GLASS_PAD) * 2 * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        canvas.translate(GLASS_PAD + halfWidth, GLASS_PAD + halfHeight)
        // 由外到内 30 层（密度 ×10）细描边叠加，宽度与透明度线性均匀过渡
        for (i in 0 until GLASS_HALO_LAYERS) {
            val t = i / (GLASS_HALO_LAYERS - 1f)
            glassHalo.strokeWidth = GLASS_HALO_OUTER + (GLASS_HALO_INNER - GLASS_HALO_OUTER) * t
            val alpha = (GLASS_HALO_ALPHA_OUTER + (GLASS_HALO_ALPHA_INNER - GLASS_HALO_ALPHA_OUTER) * t).toInt()
            glassHalo.color = (alpha shl 24) or 0x00FFFFFF
            canvas.drawPath(path, glassHalo)
        }
        canvas.drawPath(path, fill)
        canvas.drawPath(path, rim)
        return bitmap
    }

    fun column(canvas: Canvas, slot: DynamicDigitRoll.Slot, x: Float, offset: Float) {
        val dy = if (slot.changed) offset else 0f
        if (dy > 0f) glyph(canvas, slot.previous, slot.previousAngle, x, dy - DynamicDigitRoll.TRAVEL)
        if (dy < DynamicDigitRoll.TRAVEL) glyph(canvas, slot.number, slot.angle, x, dy)
    }

    private fun glyph(canvas: Canvas, number: Int, angle: Float, x: Float, y: Float) {
        if (number == DynamicDigitRoll.EMPTY) return
        val bitmap = glyphBitmaps[number] ?: run {
            val half = widths[number] / 2f
            val path = Path(glyphs[number]).apply { offset(-half, -190f) }
            bake(path, half, 190f, glassFill, glassRim).also { glyphBitmaps[number] = it }
        }
        val s = GLASS_BAKE_SCALE
        glassMatrix.setTranslate(-(GLASS_PAD + widths[number] / 2f) * s, -(GLASS_PAD + 190f) * s)
        glassMatrix.postScale(1f / s, 1f / s)
        glassMatrix.postRotate(angle - slants[number])
        glassMatrix.postTranslate(x, y)
        canvas.drawBitmap(bitmap, glassMatrix, glassBitmapPaint)
    }

    fun dot(canvas: Canvas, x: Float, y: Float, which: Int) {
        val bitmap = dotBitmaps[which] ?: run {
            val r = GLASS_DOT_RADIUS
            val path = Path().apply { addCircle(0f, 0f, r, Path.Direction.CW) }
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = if (which == 0) glassTopDot else glassBottomDot }
            bake(path, r, r, fill, glassDotRim).also { dotBitmaps[which] = it }
        }
        val s = GLASS_BAKE_SCALE
        val center = (GLASS_PAD + GLASS_DOT_RADIUS) * s
        glassMatrix.setTranslate(-center, -center)
        glassMatrix.postScale(1f / s, 1f / s)
        glassMatrix.postTranslate(x, y)
        canvas.drawBitmap(bitmap, glassMatrix, glassBitmapPaint)
    }
}
