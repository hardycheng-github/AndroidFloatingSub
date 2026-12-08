package com.hardycheng.floatingsub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenFitTest {
    @Test
    fun wideLandscapeCapsBarWidth() {
        val density = 2.75f
        val screenW = 2340
        assertEquals((560f * density).toInt(), barWidthPx(screenW, density))
    }

    @Test
    fun portraitUsesTheScreenInset() {
        val density = 2.75f
        val screenW = 1080
        val inset = (24f * density).toInt()
        assertEquals(screenW - inset * 2, barWidthPx(screenW, density))
    }

    @Test
    fun shortLandscapeClampsLiftedBar() {
        val y = clampedOffsetFromBottom(1500, screenH = 1080, chromeH = 400, marginPx = 48)
        assertTrue(y + 400 + 48 <= 1080)
        assertTrue(y < 1500)
    }

    @Test
    fun portraitOffsetStaysWhenItFits() {
        assertEquals(200, clampedOffsetFromBottom(200, 2340, 400, 48))
    }

    @Test
    fun panelStaysInsideAShortScreen() {
        val density = 2.75f
        val screenW = 1080
        assertTrue(panelWidthPx(screenW, density) <= screenW)
    }
}
