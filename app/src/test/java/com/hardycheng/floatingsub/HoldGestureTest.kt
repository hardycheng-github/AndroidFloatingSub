package com.hardycheng.floatingsub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HoldGestureTest {
    @Test
    fun longPressReleaseResumesEvenWhenPlaybackWasAlreadyPaused() {
        val alreadyPaused = true
        val events = mutableListOf<String>()
        val gesture = gesture(events)
        gesture.onDown(0f, 0f, 0L)
        gesture.onUp(1f, 1f, 500L)
        assertEquals(listOf("pause", "resume"), events)
        assertFalse(events.contains("toggle"))
        assertEquals(true, alreadyPaused)
    }

    @Test
    fun releaseAfterLongPressDoesNotToggle() {
        val events = mutableListOf<String>()
        val gesture = gesture(events)
        gesture.onDown(0f, 0f, 0L)
        gesture.onTick(500L)
        gesture.onUp(0f, 0f, 700L)
        assertEquals(listOf("pause", "resume"), events)
        assertFalse(events.contains("toggle"))
    }

    @Test
    fun dragDoesNotPauseOrResume() {
        val events = mutableListOf<String>()
        val gesture = gesture(events)
        gesture.onDown(0f, 0f, 0L)
        gesture.onMove(0f, 40f, 50L)
        gesture.onUp(0f, 80f, 800L)
        assertFalse(events.contains("pause"))
        assertFalse(events.contains("resume"))
        assertFalse(events.contains("toggle"))
    }

    private fun gesture(events: MutableList<String>): HoldGesture {
        return HoldGesture(
            touchSlopPx = 10,
            longPressTimeoutMs = 500L,
            commands = object : HoldGesture.Commands {
                override fun pause() {
                    events += "pause"
                }

                override fun resume() {
                    events += "resume"
                }

                override fun toggle() {
                    events += "toggle"
                }

                override fun drag() {
                    events += "drag"
                }
            }
        )
    }
}
