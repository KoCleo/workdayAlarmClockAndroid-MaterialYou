package com.zyyme.workdayalarmclock

import android.content.Context
import android.content.Intent
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.zyyme.workdayalarmclock.xiaozhi.XiaozhiCaption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockCaptionInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun dynamic() = checkCaption(ClockStyle.DYNAMIC)
    @Test fun flip() = checkCaption(ClockStyle.FLIP)
    @Test fun analog() = checkCaption(ClockStyle.ANALOG)
    @Test fun forest() = checkCaption(ClockStyle.FOREST)
    @Test fun deskWithHiddenLyrics() = checkCaption(ClockStyle.DESK)

    private fun checkCaption(style: ClockStyle) {
        val prefs = context.getSharedPreferences("me_settings", Context.MODE_PRIVATE)
        val saved = prefs.all
        val lyrics = MeSettings.KEY_LYRICS
        val position = MeSettings.KEY_DESK_LYRICS_POSITION
        prefs.edit().putBoolean(lyrics, false).putInt(position, LYRICS_NONE).apply()
        try {
            val intent = when (style) {
                ClockStyle.DESK -> Intent(context, DeskActivity::class.java)
                ClockStyle.FOREST -> Intent(context, ClockActivity::class.java)
                else -> FaceClockActivity.intent(context, style)
            }
            val id = when (style) {
                ClockStyle.DESK -> R.id.desk_lyrics
                ClockStyle.FOREST -> R.id.tv_top
                else -> R.id.face_lyrics
            }
            XiaozhiCaption.begin()
            XiaozhiCaption.set("聆听中…")
            val activity = instrumentation.startActivitySync(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            try {
                fun verify(expected: String?) {
                    instrumentation.waitForIdleSync()
                    instrumentation.runOnMainSync {
                        val label = activity.findViewById<TextView>(id)
                        if (expected == null) {
                            assertFalse(label.text.toString() == "明天早上八点见。")
                            if (style != ClockStyle.FOREST) assertFalse(label.isShown)
                        } else {
                            assertEquals(expected, label.text.toString())
                            assertTrue(label.isShown && label.width > 0 && label.height > 0)
                        }
                    }
                }
                verify("聆听中…")
                XiaozhiCaption.set("明天早上八点见。")
                verify("明天早上八点见。")
                instrumentation.runOnMainSync {
                    when (activity) {
                        is FaceClockActivity -> activity.refreshLyricsBar()
                        is ClockActivity -> activity.refreshLyricsBar()
                        is DeskActivity -> activity.refreshLyricsBar()
                    }
                }
                verify("明天早上八点见。")
                XiaozhiCaption.clear()
                verify(null)
            } finally {
                instrumentation.runOnMainSync { activity.finish() }
                instrumentation.waitForIdleSync()
            }
        } finally {
            XiaozhiCaption.clear()
            prefs.edit().apply {
                if (lyrics in saved) putBoolean(lyrics, saved[lyrics] as Boolean) else remove(lyrics)
                if (position in saved) putInt(position, saved[position] as Int) else remove(position)
            }.apply()
        }
    }
}
