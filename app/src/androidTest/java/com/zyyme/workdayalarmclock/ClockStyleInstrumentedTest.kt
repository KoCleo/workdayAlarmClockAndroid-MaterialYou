package com.zyyme.workdayalarmclock

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockStyleInstrumentedTest {
    @Test fun dynamicIsFirstAndDefaultButRespectsPreviousStyle() {
        val test = InstrumentationRegistry.getInstrumentation().context
        val prefs = test.getSharedPreferences("style-test", Context.MODE_PRIVATE)
        val isolated = object : ContextWrapper(test) {
            override fun getSharedPreferences(name: String, mode: Int) = prefs
        }
        prefs.edit().clear().apply()
        assertEquals(ClockStyle.DYNAMIC, ClockStyle.values().first())
        assertEquals(ClockStyle.DYNAMIC, ClockStyle.read(isolated))
        // 模拟老版本在大屏上自动写入的开关。
        MeSettings.setEnabled(isolated, MeSettings.KEY_DESK_CLOCK, true)
        assertEquals(ClockStyle.DYNAMIC, ClockStyle.read(isolated))
        ClockStyle.DESK.select(isolated)
        assertEquals(ClockStyle.DESK, ClockStyle.read(isolated))
        ClockStyle.FOREST.select(isolated)
        assertEquals(ClockStyle.FOREST, ClockStyle.read(isolated))
        MeSettings.setRaw(isolated, MeSettings.KEY_DESK_CLOCK, "true")
        assertEquals(ClockStyle.DESK, ClockStyle.read(isolated))
    }
}
