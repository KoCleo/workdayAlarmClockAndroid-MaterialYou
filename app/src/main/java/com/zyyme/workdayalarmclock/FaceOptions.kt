package com.zyyme.workdayalarmclock

import android.content.Context
import androidx.annotation.ColorInt
import com.google.android.material.R.attr

internal object FaceOptions {
    const val FORMAT = "24_hour"
    const val SECONDS = "seconds"
    const val PERIOD = "period"
    const val WEEKDAY = "weekday"
    const val DATE = "date"
    const val NUMBERS = "numbers"
    const val TICK = "tick"
    const val DIVIDER = "divider"
    const val LANDSCAPE = "landscape"
    const val AWAKE = "awake"
    const val PALETTE = "palette"
    const val GLASS = 4
    const val DYNAMIC_PALETTE_KEY = "face_dynamic_palette"
    const val OLED = "oled"

    fun paletteNames(style: ClockStyle) = if (style == ClockStyle.DYNAMIC)
        arrayOf("冰川蓝", "森林绿", "日落橙", "薰衣草紫", "液态玻璃") else arrayOf("森林绿", "暖沙色", "浅雾蓝", "深夜灰")
    val oledNames = arrayOf("关闭", "渐变换色", "彩色光点")

    fun key(style: ClockStyle, option: String) = "face_${style.name.lowercase()}_$option"

    fun enabled(context: Context, style: ClockStyle, option: String, default: Boolean = false) =
        MeSettings.isEnabled(context, key(style, option), default)

    fun choice(context: Context, style: ClockStyle, option: String) =
        MeSettings.getInt(context, key(style, option), 0)

    fun palette(context: Context, style: ClockStyle): Palette {
        val index = choice(context, style, PALETTE)
        if (style != ClockStyle.DYNAMIC) return palettes.getOrElse(index) { palettes.first() }
        return when (index) {
            // Keep the former mint slot so existing selections follow the Material green theme.
            1 -> Palette(context.colorRole(attr.colorSurface), context.smallClockPanelColor(),
                context.colorRole(attr.colorOnSurface), context.colorRole(attr.colorOnSurfaceVariant),
                context.smallClockAccent())
            2 -> dynamicPalette(0xFFFFA262.toInt())
            3 -> dynamicPalette(0xFFBA99FF.toInt())
            GLASS -> dynamicPalette(0xFFE6EEFF.toInt()).copy(glass = true)
            else -> dynamicPalette(0xFF65A0E6.toInt())
        }
    }

    private fun dynamicPalette(@ColorInt accent: Int) = Palette(
        0xFF000000.toInt(), 0xFF19212C.toInt(), 0xFFF1F6FF.toInt(), 0xFFC0CCDC.toInt(), accent
    )

    data class Palette(@ColorInt val surface: Int, @ColorInt val card: Int, @ColorInt val ink: Int,
        @ColorInt val muted: Int, @ColorInt val accent: Int, val glass: Boolean = false)

    val palettes = listOf(
        Palette(0xFF22291F.toInt(), 0xFF364131.toInt(), 0xFFEDF3E5.toInt(), 0xFFB9C7AF.toInt(), 0xFFC7DEA9.toInt()),
        Palette(0xFFF2E9D9.toInt(), 0xFFFFF6E8.toInt(), 0xFF3F2F25.toInt(), 0xFF715549.toInt(), 0xFF9B543A.toInt()),
        Palette(0xFFE2ECEF.toInt(), 0xFFF1F8FA.toInt(), 0xFF192F3A.toInt(), 0xFF48626D.toInt(), 0xFF225D78.toInt()),
        Palette(0xFF121416.toInt(), 0xFF23272A.toInt(), 0xFFE4E7EC.toInt(), 0xFFA8B3BF.toInt(), 0xFFB8D0EF.toInt())
    )
}
