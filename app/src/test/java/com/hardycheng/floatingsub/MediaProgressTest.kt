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
