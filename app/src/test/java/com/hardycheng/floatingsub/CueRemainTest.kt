package com.hardycheng.floatingsub

import org.junit.Assert.assertEquals
import org.junit.Test

class CueRemainTest {
    @Test
    fun startOfCueIsFull() {
        assertEquals(1f, CueRemain.fraction(1_000L, 1_000L, 9_000L), 0.001f)
        assertEquals(CueRemain.STEPS, CueRemain.bucket(1f))
    }

    @Test
    fun middleOfCueIsHalf() {
        assertEquals(0.5f, CueRemain.fraction(5_000L, 1_000L, 9_000L), 0.001f)
        assertEquals(12, CueRemain.bucket(0.5f))
    }

    @Test
    fun endOfCueIsEmpty() {
        assertEquals(0f, CueRemain.fraction(9_000L, 1_000L, 9_000L), 0.001f)
        assertEquals(0, CueRemain.bucket(0f))
    }

    @Test
    fun pastTheCueStaysEmpty() {
        assertEquals(0f, CueRemain.fraction(12_000L, 1_000L, 9_000L), 0.001f)
    }

    @Test
    fun beforeTheCueStaysFull() {
        assertEquals(1f, CueRemain.fraction(0L, 1_000L, 9_000L), 0.001f)
    }

    @Test
    fun zeroLengthCueIsEmpty() {
        assertEquals(0f, CueRemain.fraction(5L, 5L, 5L), 0.001f)
        assertEquals(0, CueRemain.bucket(0f))
    }
}
