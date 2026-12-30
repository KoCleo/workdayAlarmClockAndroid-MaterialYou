package com.zyyme.workdayalarmclock

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.widget.TextViewCompat
import com.google.android.material.R.attr
import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton

internal enum class ClockStyle(val label: String) {
    DYNAMIC("灵动数字"), FOREST("Material 绿荫"), DESK("大屏四宫格"), FLIP("翻页"), ANALOG("钟表");

    val isExtraFace get() = this == FLIP || this == ANALOG || this == DYNAMIC

    fun select(context: Context) {
        MeSettings.setString(context, MeSettings.KEY_CLOCK_STYLE, name)
        MeSettings.setEnabled(context, MeSettings.KEY_DESK_CLOCK, this == DESK)
    }

    companion object {
        fun fromName(name: String?) = values().firstOrNull { it.name == name }
        fun read(context: Context) = fromName(MeSettings.getString(context, MeSettings.KEY_CLOCK_STYLE, ""))
            ?: if (MeSettings.isEnabled(context, MeSettings.KEY_DESK_CLOCK)) DESK else DYNAMIC
    }
}

internal fun showClockStylePicker(host: Context, onSelected: (ClockStyle) -> Unit,
    onSettings: (ClockStyle) -> Unit): AlertDialog {
    val builder = workdayDialog(host)
    val themedContext = builder.context
    val primary = themedContext.colorRole(attr.colorPrimary)
    val onSurface = themedContext.colorRole(attr.colorOnSurface)
    val onSurfaceVariant = themedContext.colorRole(attr.colorOnSurfaceVariant)
    val dividerColor = ColorUtils.blendARGB(themedContext.colorRole(attr.colorSurfaceVariant),
        themedContext.colorRole(attr.colorOutline), .38f)
    val radioTint = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(primary, onSurfaceVariant)
    )
    val dividerWidth = host.resources.getDimensionPixelSize(R.dimen.clock_style_divider_width)
    val selected = ClockStyle.read(host)
    val compact = host.resources.configuration.screenWidthDp in 1..300 ||
        host.resources.configuration.screenHeightDp in 1..320
    val inset = host.dp(if (compact) 10 else 24)
    val rows = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(inset, host.dp(if (compact) 6 else 16), inset, 0)
    }
    val content = ScrollView(host).apply {
        isVerticalScrollBarEnabled = false
        addView(rows)
    }
    val body = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    builder.setView(if (compact) body else content)
    if (compact) {
        builder.setBackgroundInsetTop(host.dp(4)).setBackgroundInsetBottom(host.dp(4))
            .setBackgroundInsetStart(host.dp(8)).setBackgroundInsetEnd(host.dp(8))
            .setCustomTitle(TextView(themedContext).apply {
                text = "时钟样式"
                gravity = Gravity.CENTER_VERTICAL
                minHeight = host.dp(38)
                setPadding(host.dp(18), 0, host.dp(18), 0)
                TextViewCompat.setTextAppearance(this, dialogTitleAppearance(host))
                setTextColor(onSurface)
                ViewCompat.setAccessibilityHeading(this, true)
            })
    } else builder.setTitle("时钟样式").setNegativeButton("取消", null)
    val dialog = builder.create()
    for (style in ClockStyle.values()) {
        val row = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        val radio = MaterialRadioButton(themedContext).apply {
            text = style.label
            isChecked = style == selected
            buttonTintList = radioTint
            TextViewCompat.setTextAppearance(this, R.style.TextAppearance_Workday_DialogBody)
            setTextColor(onSurface)
            ViewCompat.setPaddingRelative(
                this, ViewCompat.getPaddingStart(this) + host.dp(if (compact) 3 else 5),
                paddingTop, ViewCompat.getPaddingEnd(this), paddingBottom
            )
            if (compact) minimumHeight = host.dp(44)
            setOnClickListener {
                onSelected(style)
                dialog.dismiss()
            }
        }
        val separator = View(host).apply { setBackgroundColor(dividerColor) }
        val gear = AppCompatImageButton(themedContext).apply {
            setImageResource(R.drawable.ui_settings_rounded)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "${style.label}设置"
            styleIcon(Color.TRANSPARENT, onSurfaceVariant, inset = if (compact) 6 else 10)
            setOnClickListener { onSettings(style) }
        }
        row.addView(radio, LinearLayout.LayoutParams(0, -2, 1f).apply { gravity = Gravity.CENTER_VERTICAL })
        row.addView(separator, LinearLayout.LayoutParams(dividerWidth, host.dp(22)))
        row.addView(gear, LinearLayout.LayoutParams(host.dp(if (compact) 40 else 48), host.dp(if (compact) 44 else 48)))
        rows.addView(row, LinearLayout.LayoutParams(-1, -2))
    }
    if (compact) {
        val safeHeight = (host as? ScreenShapeActivity)?.screenShape?.height?.takeIf { it > 0 }
            ?: host.dp(host.resources.configuration.screenHeightDp)
        val titleHeight = host.dp(38)
        val actionHeight = host.dp(42)
        val rowsHeight = rows.paddingTop + rows.childCount * host.dp(44)
        val available = safeHeight - titleHeight - actionHeight - host.dp(18)
        val contentHeight = minOf(rowsHeight, available.coerceAtLeast(host.dp(44)))
        body.addView(content, LinearLayout.LayoutParams(-1, contentHeight))
        content.isVerticalScrollBarEnabled = true
        body.addView(MaterialButton(themedContext, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            text = "取消"
            setTextColor(primary)
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(-2, actionHeight).apply {
            gravity = Gravity.END
            rightMargin = inset
        })
    }
    // Match the fullscreen console so the status bar does not clip short dialogs.
    if (compact) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    dialog.show()
    if (compact && host is ScreenShapeActivity) {
        val width = minOf(host.screenShape.width - host.dp(12), host.dp(288))
        if (width > 0) dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    return dialog
}
