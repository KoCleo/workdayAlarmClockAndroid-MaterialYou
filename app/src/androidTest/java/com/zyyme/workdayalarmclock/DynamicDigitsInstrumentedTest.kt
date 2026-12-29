package com.zyyme.workdayalarmclock

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DynamicDigitsInstrumentedTest {
    private val digits = DynamicDigits()

    private fun render(now: Long, stacked: Boolean): Bitmap {
        val shape = if (stacked) ScreenOutline(ScreenMode.SQUARE, 320, 640)
            else ScreenOutline(ScreenMode.SQUARE, 640, 320)
        val image = Bitmap.createBitmap(shape.width, shape.height, Bitmap.Config.ARGB_8888)
        digits.draw(Canvas(image), shape, null, Color.CYAN, stacked, now)
        return image
    }

    private fun bounds(image: Bitmap, top: Int = 0, bottom: Int = image.height): Rect {
        val pixels = IntArray(image.width * (bottom - top))
        image.getPixels(pixels, 0, image.width, 0, top, image.width, bottom - top)
        val rect = Rect()
        for (i in pixels.indices) {
            if (pixels[i] == Color.TRANSPARENT) continue
            val x = i % image.width
            val y = top + i / image.width
            rect.union(x, y, x + 1, y + 1)
        }
        assertFalse(rect.isEmpty)
        return rect
    }

    @Test fun centersTheTimeInLandscapeAndEachRowInPortrait() {
        for (time in listOf(1453, 114, 1901, 1111, 0, 2359)) {
            digits.setTime(time / 100, time % 100, 0, false)
            // Allow for the independent tilt at each outer edge.
            assertEquals(320f, bounds(render(0, false)).exactCenterX(), 11f)
            val portrait = render(0, true)
            assertEquals(160f, bounds(portrait, 0, 320).exactCenterX(), 11f)
            assertEquals(160f, bounds(portrait, 320, 640).exactCenterX(), 11f)
        }
    }

    @Test fun widerMinuteSlidesHoursLeftWithoutResizingOrBouncingInLandscape() {
        digits.setTime(14, 51, 0, false)
        val before = bounds(render(0, false))
        digits.setTime(14, 52, 100, true)
        assertEquals(before, bounds(render(100, false)))
        val midway = bounds(render(350, false)).left
        val last = render(1500, false)
        val after = bounds(last)
        assertTrue(after.left < midway && midway < before.left)
        assertEquals(after.left, bounds(render(820, false)).left)
        assertEquals(before.height().toFloat(), after.height().toFloat(), 8f)
        assertTrue(last.sameAs(render(3000, false)))
    }

    @Test fun changingMinutesDoesNotMoveTheHourRowInPortrait() {
        fun hours(image: Bitmap) = Bitmap.createBitmap(image, 0, 0, image.width, image.height / 2)
        digits.setTime(14, 51, 0, false)
        val before = render(0, true)
        digits.setTime(14, 52, 100, true)
        val moving = render(350, true)
        val last = render(1500, true)
        assertFalse(before.sameAs(moving))
        assertFalse(moving.sameAs(last))
        assertTrue(hours(before).sameAs(hours(moving)))
        assertTrue(hours(before).sameAs(hours(last)))
    }
}
