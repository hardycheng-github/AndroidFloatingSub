package com.hardycheng.floatingsub

import org.junit.Assert.assertEquals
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
}
