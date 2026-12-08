package com.hardycheng.floatingsub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HoldGestureTest {
    @Test
    fun downActsBeforeAnyWait() {
        val events = mutableListOf<String>()
        val gesture = gesture(events)
        gesture.onDown(0f, 0f, 0L)
        assertEquals(listOf("press"), events)
    }

    @Test
    fun shortReleaseIsATap() {
        val events = mutableListOf<String>()
        val gesture = gesture(events)
        gesture.onDown(0f, 0f, 0L)
        gesture.onUp(1f, 1f, 80L)
        assertEquals(listOf("press", "tap"), events)
    }

    @Test
    fun longerReleaseContinues() {
        val events = mutableListOf<String>()
        val gesture = gesture(events)
        gesture.onDown(0f, 0f, 0L)
        gesture.onUp(1f, 1f, 500L)
        assertEquals(listOf("press", "hold"), events)
        assertFalse(events.contains("tap"))
    }

    @Test
    fun moveKeepsThePressUntilFingerUp() {
        val events = mutableListOf<String>()
        val gesture = gesture(events)
        gesture.onDown(0f, 0f, 0L)
        gesture.onMove(0f, 40f)
        gesture.onMove(0f, 400f)
        assertEquals(listOf("press"), events)
        gesture.onUp(0f, 800f, 800L)
        assertEquals(listOf("press", "hold"), events)
    }

    @Test
    fun leavingTheWindowDoesNotPlayUntilFingerUp() {
        val events = mutableListOf<String>()
        val gesture = gesture(events)
        gesture.onDown(10f, 10f, 0L)
        gesture.onMove(-80f, -120f)
        assertEquals(listOf("press"), events)
        gesture.onUp(-80f, -200f, 500L)
        assertEquals(listOf("press", "hold"), events)
    }

    @Test
    fun cancelDoesNotPlay() {
        val events = mutableListOf<String>()
        val gesture = gesture(events)
        gesture.onDown(0f, 0f, 0L)
        gesture.onMove(40f, 0f)
        gesture.cancel()
        assertEquals(listOf("press"), events)
    }

    private fun gesture(events: MutableList<String>): HoldGesture {
        return HoldGesture(
            touchSlopPx = 10,
            tapTimeoutMs = 200L,
            commands = object : HoldGesture.Commands {
                override fun press() {
                    events += "press"
                }

                override fun tap() {
                    events += "tap"
                }

                override fun holdRelease() {
                    events += "hold"
                }
            }
        )
    }
}
