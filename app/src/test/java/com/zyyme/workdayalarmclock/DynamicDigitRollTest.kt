package com.zyyme.workdayalarmclock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DynamicDigitRollTest {
    private val roll = DynamicDigitRoll()

    @Test fun onlyChangedPositionsRollAndKeepTheirOutgoingTilt() {
        roll.setTime(1, 14, 0, false)
        val before = roll.slots.map { it.angle }
        roll.setTime(1, 15, 100, true)
        assertEquals(listOf(false, false, false, true), roll.slots.map { it.changed })
        assertEquals(before, roll.slots.map { it.previousAngle })
        assertEquals(before.take(3), roll.slots.take(3).map { it.angle })
        assertTrue(roll.slots.drop(1).all { abs(it.angle) in 1f..4.5f })
    }

    @Test fun unpaddedHoursStillAnimateWhenTheTensSlotIsEmpty() {
        roll.setTime(8, 0, 0, true)
        assertFalse(roll.isMoving(0))
        assertEquals(listOf(DynamicDigitRoll.EMPTY, 8, 0, 0), roll.slots.map { it.number })
        roll.setTime(8, 1, 100, true)
        assertTrue(roll.isMoving(100))
        assertEquals(listOf(false, false, false, true), roll.slots.map { it.changed })
        roll.setTime(9, 59, 2000, false)
        roll.setTime(10, 0, 3000, true)
        assertTrue(roll.isMoving(3000))
        assertEquals(DynamicDigitRoll.EMPTY, roll.slots[0].previous)
        assertEquals(listOf(1, 0, 0, 0), roll.slots.map { it.number })
    }

    @Test fun handlesCarriesAndMidnight() {
        roll.setTime(23, 59, 0, false)
        roll.setTime(0, 0, 1000, true)
        assertEquals(listOf(2, 3, 5, 9), roll.slots.map { it.previous })
        assertTrue(roll.slots.all { it.changed })
        assertEquals(listOf(DynamicDigitRoll.EMPTY, 0, 0, 0), roll.slots.map { it.number })
        roll.setTime(0, 59, 2000, false)
        roll.setTime(1, 0, 3000, true)
        assertEquals(listOf(false, true, true, true), roll.slots.map { it.changed })
    }

    @Test fun rollsUpThenSettlesWithSmallerReboundInPortrait() {
        roll.setTime(16, 37, 0, false)
        roll.setTime(16, 38, 1000, true)
        assertEquals(DynamicDigitRoll.TRAVEL, roll.offset(1000, false), .01f)
        assertTrue(roll.offset(1250, false) in 220f..280f)
        assertEquals(0f, roll.offset(1500, false), 10f)
        assertTrue(roll.offset(1720, false) in -65f..-50f)
        assertTrue(roll.offset(1720, true) in -13f..-9f)
        assertTrue(roll.offset(2000, false) in -45f..-20f)
        assertFalse(roll.isMoving(2340))
        assertEquals(0f, roll.offset(2340, false), 0f)
    }

    @Test fun horizontalLayoutSettlesBeforeTheVerticalRebound() {
        roll.setTime(14, 51, 0, false)
        roll.setTime(14, 52, 1000, true)
        assertEquals(0f, roll.layoutProgress(1000), 0f)
        assertEquals(.5f, roll.layoutProgress(1250), .001f)
        assertEquals(1f, roll.layoutProgress(1500), 0f)
        assertTrue(roll.offset(1720, false) < 0f)
        assertEquals(1f, roll.layoutProgress(1720), 0f)
    }

    @Test fun noAnimationOnFirstDrawOrWhenDisabled() {
        roll.setTime(11, 11, 100, true)
        assertFalse(roll.isMoving(100))
        assertEquals(1f, roll.layoutProgress(100), 0f)
        roll.setTime(11, 12, 200, false)
        assertFalse(roll.isMoving(200))
        assertEquals(1f, roll.layoutProgress(200), 0f)
        assertEquals(0f, roll.offset(200, true), 0f)
    }
}
