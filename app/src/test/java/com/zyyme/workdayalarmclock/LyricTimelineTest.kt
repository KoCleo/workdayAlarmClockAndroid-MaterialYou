package com.zyyme.workdayalarmclock

import org.junit.Assert.*
import org.junit.Test

class LyricTimelineTest {
    @Test fun scrollFollowsTheTimeBetweenDisplayedLinesEvenWhenRepeated() {
        val song = LyricTimeline.fromLrc("[00:00]same\n[00:02.20]same\n[00:08.20]end")
        assertEquals(2000, song.frameAt(0)!!.durationMs)
        assertEquals(0f, song.frameAt(200)!!.scrollFraction(0), 0f)
        assertEquals(0.5f, song.frameAt(1000)!!.scrollFraction(0), 0.001f)
        assertEquals(1f, song.frameAt(1800)!!.scrollFraction(0), 0f)
        assertEquals(0, song.frameAt(2000)!!.elapsedMs)
        assertTrue(song.frameAt(3000)!!.scrollFraction(0) < 0.2f)
        assertTrue(song.frameAt(7500)!!.scrollFraction(0) > song.frameAt(4000)!!.scrollFraction(0))
        assertNull(song.frameAt(8000)!!.durationMs)
        assertEquals(3000, song.frameAt(8000, 11000)!!.durationMs)
    }

    @Test fun shortWindowsScaleBothReadingPauses() {
        val song = LyricTimeline.fromLrc("[00:01]one\n[00:01.08]two")
        assertNull(song.frameAt(799))
        assertEquals(0f, song.frameAt(810)!!.scrollFraction(0), 0f)
        assertEquals(0.5f, song.frameAt(820)!!.scrollFraction(20), 0.001f)
        assertEquals(1f, song.frameAt(870)!!.scrollFraction(0), 0f)
    }

    @Test fun emptyMarkersPreserveLastLineAndDoNotOverrideDuplicateTimestamps() {
        val lyrics = LyricTimeline.fromLrc("[00:01]First\n[00:01]\n[00:03.00] \n[00:07.00]Second\n[00:09]")
        assertNull(lyrics.textAt(0))
        assertEquals("First", lyrics.textAt(4000))
        assertEquals("Second", lyrics.textAt(10000))
        assertEquals("First", lyrics.textAt(1500))
    }

    @Test fun lrcRetainsMultipleTagsOffsetsAndTranslation() {
        val lyrics = LyricTimeline.fromLrc("[offset:+500]\n[00:02.10][00:05.20]Original", "[00:05.700]Translation")
        assertNull(lyrics.textAt(2300))
        assertEquals("Original\n", lyrics.textAt(2400))
        assertEquals("Original\nTranslation", lyrics.textAt(6000))
        assertTrue(LyricTimeline.fromLrc("[00:00]\n[00:20]  ").isEmpty)
    }

    @Test fun longGapBetweenLinesKeepsPreviousLineWithoutWaitingForNextLine() {
        // Regression: after seeking back into a 21 second gap the previous line must stay on
        // screen; only the next line timestamp may change it.
        val lyrics = LyricTimeline.fromLrc("[00:00]First\n[00:04]\n[00:25]Second")
        assertEquals("First", lyrics.textAt(4000))
        assertEquals("First", lyrics.textAt(15000))
        assertEquals("First", lyrics.textAt(24000))
        // The timeline advances lines up to 200ms early by design.
        assertEquals("Second", lyrics.textAt(24800))
        assertEquals("Second", lyrics.textAt(25000))
        // Seeking back from the second line into the gap and before the first line.
        assertEquals("First", lyrics.textAt(10000))
        assertEquals("Second", lyrics.textAt(30000))
        assertNull(lyrics.textAt(-500))
    }

    @Test fun introWithoutContentIsBlankUntilFirstLine() {
        val lyrics = LyricTimeline.fromLrc("[00:08]Late intro line")
        assertNull(lyrics.textAt(0))
        assertNull(lyrics.textAt(7000))
        assertEquals("Late intro line", lyrics.textAt(7800))
        assertEquals("Late intro line", lyrics.textAt(20000))
    }

    @Test fun songProtocolAcceptsLegacyAndSourceQualifiedIds() {
        assertEquals(LyricSong("123", "netease"), LyricSong.fromProtocol("123"))
        assertEquals(LyricSong("123", "netease"), LyricSong.fromProtocol(" 123  netease "))
        assertEquals(LyricSong("003xx29F3fPWK2", "qq"), LyricSong.fromProtocol("003xx29F3fPWK2 qq"))
        assertTrue(checkNotNull(LyricSong.fromProtocol("A01_2 kugou")).supportsLyrics)
        assertFalse(checkNotNull(LyricSong.fromProtocol("123 other")).supportsLyrics)
        assertNull(LyricSong.fromProtocol("-1 netease"))
        assertNull(LyricSong.fromProtocol(""))
    }
}
