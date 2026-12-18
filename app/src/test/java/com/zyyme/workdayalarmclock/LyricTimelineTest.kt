package com.zyyme.workdayalarmclock

import org.junit.Assert.*
import org.junit.Test

class LyricTimelineTest {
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
