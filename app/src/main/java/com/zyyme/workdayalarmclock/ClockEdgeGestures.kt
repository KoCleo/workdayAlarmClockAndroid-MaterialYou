package com.zyyme.workdayalarmclock

import android.app.Activity
import android.content.Context
import android.content.Context.AUDIO_SERVICE
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

/** A deliberate upward swipe on the face, not a short tap or a diagonal scroll. */
internal fun Context.isClockMenuSwipe(first: MotionEvent, last: MotionEvent): Boolean {
    val rise = first.y - last.y
    return rise > dp(38) && rise > abs(last.x - first.x) * 1.35f
}

/** Only take over a clock tap/swipe after a vertical drag crosses touch slop. */
internal class ClockEdgeGestures(private val host: Activity, private val detector: GestureDetector) : View.OnTouchListener {
    private val slop = ViewConfiguration.get(host).scaledTouchSlop
    private var downY = 0f
    private var edge = 0
    private var dragging = false
    private var initial = 0f
    private var last = -1
    private var systemBrightness = false
    private val audio = host.getSystemService(AUDIO_SERVICE) as AudioManager

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = false
                downY = event.y
                edge = when {
                    event.x < view.width * .08f -> -1
                    event.x > view.width * .92f -> 1
                    else -> 0
                }
            }
            MotionEvent.ACTION_MOVE -> if (edge != 0 && view.height > 0) {
                val dy = downY - event.y
                if (!dragging && abs(dy) > slop) {
                    dragging = true
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    detector.onTouchEvent(cancel)
                    cancel.recycle()
                    last = -1
                    initial = if (edge > 0) {
                        audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                            audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    } else {
                        systemBrightness = Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(host)
                        val level = host.window.attributes.screenBrightness
                        if (!systemBrightness && level >= 0f) level else
                            Settings.System.getInt(host.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
                    }
                }
                if (dragging) adjust((initial + dy * 2f / view.height).coerceIn(0f, 1f))
            }
        }
        if (!dragging) detector.onTouchEvent(event)
        return true
    }

    private fun adjust(fraction: Float) {
        val max = if (edge > 0) audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) else 255
        val level = (fraction * max).roundToInt()
        if (level == last) return
        last = level
        if (edge > 0) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI)
            return
        }
        if (systemBrightness) {
            systemBrightness = try {
                Settings.System.putInt(host.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) &&
                    Settings.System.putInt(host.contentResolver, Settings.System.SCREEN_BRIGHTNESS, level)
            } catch (_: SecurityException) { false }
        }
        host.window.attributes = host.window.attributes.apply {
            screenBrightness = if (systemBrightness) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else fraction
        }
    }
}
