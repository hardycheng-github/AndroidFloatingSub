package com.hardycheng.floatingsub

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaProgressTest {
    @Test
    fun playingPositionAdvancesFromLastUpdate() {
        val estimated = estimateMediaPosition(
            positionMs = 10_000L,
            lastUpdateElapsedMs = 1_000L,
            playbackSpeed = 1.5f,
            playing = true,
            nowElapsedMs = 1_400L
        )
        assertEquals(10_600L, estimated)
    }

    @Test
    fun pausedPositionStaysAtReportedPosition() {
        val estimated = estimateMediaPosition(
            positionMs = 10_000L,
            lastUpdateElapsedMs = 1_000L,
            playbackSpeed = 1f,
            playing = false,
            nowElapsedMs = 5_000L
        )
        assertEquals(10_000L, estimated)
    }

    @Test
    fun playingWithZeroSpeedStillAdvances() {
        val estimated = estimateMediaPosition(
            positionMs = 10_000L,
            lastUpdateElapsedMs = 1_000L,
            playbackSpeed = 0f,
            playing = true,
            nowElapsedMs = 1_500L
        )
        assertEquals(10_500L, estimated)
    }

    @Test
    fun wallClockUpdateAdvances() {
        val nowElapsed = 10_000L
        val nowWall = 1_700_000_000_000L
        val aligned = alignUpdateElapsed(nowWall - 400L, nowElapsed, nowWall)
        val estimated = estimateMediaPosition(
            positionMs = 10_000L,
            lastUpdateElapsedMs = aligned,
            playbackSpeed = 1f,
            playing = true,
            nowElapsedMs = nowElapsed
        )
        assertEquals(10_400L, estimated)
    }

    @Test
    fun elapsedUpdateIsNotConverted() {
        val aligned = alignUpdateElapsed(1_000L, 1_400L, 1_700_000_000_000L)
        assertEquals(1_000L, aligned)
    }

    @Test
    fun missingUpdateTimeDoesNotJump() {
        val estimated = estimateMediaPosition(
            positionMs = 10_000L,
            lastUpdateElapsedMs = 0L,
            playbackSpeed = 1f,
            playing = true,
            nowElapsedMs = 50_000L
        )
        assertEquals(10_000L, estimated)
    }

    @Test
    fun youtubeSessionWinsOverAnotherPlayingApp() {
        val sessions = listOf(
            SessionCandidate("com.other.player", playing = true, positionKnown = true),
            SessionCandidate(YOUTUBE_PACKAGE, playing = false, positionKnown = true)
        )
        assertEquals(1, chooseSessionIndex(sessions))
    }

    @Test
    fun activeSessionIsUsedWhenYoutubeIsAbsent() {
        val sessions = listOf(
            SessionCandidate("com.other.player", playing = false, positionKnown = true),
            SessionCandidate("com.second.player", playing = true, positionKnown = true)
        )
        assertEquals(1, chooseSessionIndex(sessions))
    }
}
