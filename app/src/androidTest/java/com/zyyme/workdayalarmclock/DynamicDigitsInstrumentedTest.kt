package com.zyyme.workdayalarmclock

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DynamicDigitsInstrumentedTest {
    @Test fun changingMinuteWidthLeavesOtherPositionsAndScaleUntouched() {
        for (stacked in listOf(false, true)) {
            val shape = if (stacked) ScreenOutline(ScreenMode.SQUARE, 320, 640)
                else ScreenOutline(ScreenMode.SQUARE, 640, 320)
            val digits = DynamicDigits()
            fun render(now: Long): Bitmap {
                val image = Bitmap.createBitmap(shape.width, shape.height, Bitmap.Config.ARGB_8888)
                digits.draw(Canvas(image), shape, null, Color.CYAN, stacked, now)
                return image
            }
            // Compare the hours and (landscape) colon, excluding the overlapping minute pair.
            fun fixedArea(frame: Bitmap): Bitmap = if (stacked)
                Bitmap.createBitmap(frame, 0, 0, shape.width, shape.height / 2)
            else Bitmap.createBitmap(frame, 0, 0, shape.width * 2 / 3, shape.height)
            digits.setTime(11, 11, 0, false)
            val first = render(0)
            digits.setTime(11, 12, 100, true)
            val moving = render(350)
            val last = render(1500)
            assertFalse(first.sameAs(moving))
            assertFalse(moving.sameAs(last))
            assertTrue(fixedArea(first).sameAs(fixedArea(moving)))
            assertTrue(fixedArea(first).sameAs(fixedArea(last)))
            assertTrue(last.sameAs(render(3000)))
        }
    }
}
