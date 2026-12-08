package com.hardycheng.floatingsub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackClockTest {
    @Test
    fun seekPausedKeepsTheFineOffsetAndStaysOnTheSentence() {
        val clock = PlaybackClock()
        clock.offsetMs = 200L
        clock.userPlay(0L)
        clock.seekPaused(9_800L, 5_000L)
        assertTrue(clock.isPaused())
        assertEquals(9_800L, clock.rawPositionMs(20_000L))
        assertEquals(10_000L, clock.displayPositionMs(20_000L))
        assertEquals(200L, clock.offsetMs)
    }

    @Test
    fun repeatedSampleKeepsAdvancingWhilePlaying() {
        val clock = PlaybackClock()
        clock.onMedia(true, 10_000L, true, 1f, 1_000L)
        val mid = clock.rawPositionMs(2_000L)
        clock.onMedia(true, 10_000L, true, 1f, 2_000L)
        assertEquals(mid, clock.rawPositionMs(2_000L))
        assertTrue(clock.rawPositionMs(3_000L) > mid)
        assertFalse(clock.isPaused())
    }

    @Test
    fun resumeFollowsTheNewMediaTime() {
        val clock = PlaybackClock()
        clock.onMedia(true, 5_000L, true, 1f, 0L)
        clock.onMedia(true, 5_000L, false, 1f, 1_000L)
        assertFalse(clock.isPaused())
        clock.onMedia(true, 5_000L, false, 1f, 1_500L)
        assertTrue(clock.isPaused())
        clock.onMedia(true, 20_000L, true, 1f, 2_000L)
        assertFalse(clock.isPaused())
        assertEquals(20_000L, clock.rawPositionMs(2_000L))
        assertEquals(21_000L, clock.rawPositionMs(3_000L))
    }

    @Test
    fun manualModeIgnoresMediaSamples() {
        val clock = PlaybackClock()
        clock.switchToManual(0L)
        clock.onMedia(true, 8_000L, true, 1f, 1_000L)
        assertEquals(1_000L, clock.rawPositionMs(1_000L))
    }
}
