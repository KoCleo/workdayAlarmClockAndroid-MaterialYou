package com.zyyme.workdayalarmclock

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/**
 * MaterialTimePicker 的小时/分钟显示容器。
 *
 * 横屏时小时在上、分钟在下，中间用横向冒号；竖屏（含物理方屏）时小时在左、
 * 分钟在右，中间用普通纵向冒号。方屏必须按真实屏幕尺寸判断，不能只看配置方向。
 */
class TimeDisplayLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    override fun onFinishInflate() {
        super.onFinishInflate()
        val portrait = context.isPortraitDisplay()
        orientation = if (portrait) HORIZONTAL else VERTICAL
        gravity = if (portrait) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
        findViewById<View>(R.id.time_colon_vertical)?.visibility =
            if (portrait) View.VISIBLE else View.GONE
        findViewById<View>(R.id.time_colon_horizontal)?.visibility =
            if (portrait) View.GONE else View.VISIBLE
    }
}
