package com.zyyme.workdayalarmclock

import android.graphics.Bitmap
import androidx.core.graphics.ColorUtils
import kotlin.math.min

/** Choose contrasting clock ink from the image region that CENTER_CROP actually displays. */
internal object DeskWallpaperTone {
    fun prefersLightText(bitmap: Bitmap, viewWidth: Int, viewHeight: Int,
        badgeBand: Double? = null): Boolean {
        val width = bitmap.width.toDouble()
        val height = bitmap.height.toDouble()
        val aspect = viewWidth.coerceAtLeast(1).toDouble() / viewHeight.coerceAtLeast(1)
        val cropWidth = min(width, height * aspect)
        val cropHeight = min(height, width / aspect)
        val left = (width - cropWidth) / 2.0
        val top = (height - cropHeight) / 2.0
        fun sample(x: Double, y: Double): Double {
            val px = (left + cropWidth * x).toInt().coerceIn(0, bitmap.width - 1)
            val py = (top + cropHeight * y).toInt().coerceIn(0, bitmap.height - 1)
            return ColorUtils.calculateLuminance(bitmap.getPixel(px, py))
        }
        return if (badgeBand == null) prefersLightText(::sample)
        else prefersLightTextInBadgeBand(badgeBand, ::sample)
    }

    internal fun prefersLightTextInBadgeBand(centerY: Double, luminanceAt: (Double, Double) -> Double): Boolean {
        val center = centerY.coerceIn(.05, .95)
        var sum = 0.0
        for (y in 0 until 5) for (x in 0 until 9) {
            sum += luminanceAt(.2 + .6 * (x + .5) / 9, center + .02 * (y - 2))
        }
        return sum / 45 < .179
    }

    internal fun prefersLightText(luminanceAt: (Double, Double) -> Double): Boolean {
        var weightedLuminance = 0.0
        var samples = 0
        for (y in 0 until 12) for (x in 0 until 12) {
            // The footer is weighted because it carries both the clock and date by default.
            val weight = if (x < 6 && y >= 8) 3 else 1
            val luma = luminanceAt((x + .5) / 12, (y + .5) / 12)
            weightedLuminance += luma * weight
            samples += weight
        }
        // Relative luminance at which white and black have approximately equal contrast.
        return weightedLuminance / samples < .179
    }
}
