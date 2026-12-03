package com.zyyme.workdayalarmclock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskWallpaperToneTest {
    @Test fun darkWallpaperUsesWhiteInk() = assertTrue(DeskWallpaperTone.prefersLightText { _, _ -> .04 })
    @Test fun brightWallpaperUsesBlackInk() = assertFalse(DeskWallpaperTone.prefersLightText { _, _ -> .8 })
    @Test fun badgeInkUsesTheBandBehindTheClock() {
        assertFalse(DeskWallpaperTone.prefersLightTextInBadgeBand(.12) { _, y -> if (y < .2) .75 else .02 })
        assertTrue(DeskWallpaperTone.prefersLightTextInBadgeBand(.12) { _, y -> if (y < .2) .02 else .75 })
    }
    @Test fun clockAreaGetsMoreWeight() {
        assertFalse(DeskWallpaperTone.prefersLightText { x, y -> if (x < .5 && y >= 2.0 / 3) .55 else .06 })
    }
}
