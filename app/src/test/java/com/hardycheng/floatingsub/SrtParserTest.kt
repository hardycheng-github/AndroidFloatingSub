package com.hardycheng.floatingsub

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.fail
import org.junit.Test

class SrtParserTest {
    @Test
    fun bilingualLinesKeepEnglishThenChinese() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,000
            Hello world
            你好
            世界

            2
            00:00:05,000 --> 00:00:06,000
            Next
        """.trimIndent()
        val cues = SrtParser.parse(srt.toByteArray(StandardCharsets.UTF_8))
        assertEquals(2, cues.size)
        assertEquals("Hello world", cues[0].english)
        assertEquals("你好\n世界", cues[0].chinese)
        assertEquals(cues[0], SrtParser.findCue(cues, 1_000L))
        assertEquals(cues[0], SrtParser.findCue(cues, 3_999L))
        assertEquals(0, SrtParser.currentIndex(cues, 1_000L))
        assertEquals("Next", cues[1].english)
        assertEquals("", cues[1].chinese)
        assertEquals("Hello world\n你好\n世界", SrtParser.fadedPreviousText(cues, 5_000L, includeChinese = true))
    }

    @Test
    fun acceptsCommaAndPeriodTimestamps() {
        val srt = """
            1
            00:00:01,500 --> 00:00:02,250
            Comma

            00:00:03.000 --> 00:00:04.500
            Period
        """.trimIndent()
        val cues = SrtParser.parse(srt.toByteArray(StandardCharsets.UTF_8))
        assertEquals(1_500L, cues[0].startMs)
        assertEquals(2_250L, cues[0].endMs)
        assertEquals(3_000L, cues[1].startMs)
        assertEquals(4_500L, cues[1].endMs)
        assertEquals("Period", cues[1].english)
    }

    @Test
    fun skipsBrokenBlocks() {
        val srt = """
            1
            not a time line
            Nope

            2
            00:00:03,000 --> 00:00:04,000
            Keep
            留下
        """.trimIndent()
        val cues = SrtParser.parse(srt.toByteArray(StandardCharsets.UTF_8))
        assertEquals(1, cues.size)
        assertEquals("Keep", cues[0].english)
        assertEquals("留下", cues[0].chinese)
    }

    @Test
    fun utf8FailureFallsBackToBig5() {
        val big5 = Charset.forName("MS950")
        val text = "1\n00:00:01,000 --> 00:00:02,000\nHello\n中文\n"
        val bytes = text.toByteArray(big5)
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        try {
            decoder.decode(ByteBuffer.wrap(bytes))
            fail("expected invalid utf-8")
        } catch (_: CharacterCodingException) {
            // The file is not strict UTF-8, so the parser must try MS950.
        }
        val cues = SrtParser.parse(bytes)
        assertEquals("Hello", cues.single().english)
        assertEquals("中文", cues.single().chinese)
    }

    @Test
    fun gapKeepsNearestCueAndPrefersTheCueThatJustEnded() {
        val srt = """
            1
            00:00:01,000 --> 00:00:04,000
            First

            2
            00:00:05,000 --> 00:00:06,000
            Second
        """.trimIndent()
        val cues = SrtParser.parse(srt.toByteArray(StandardCharsets.UTF_8))
        assertEquals(0, SrtParser.currentIndex(cues, 4_000L))
        assertEquals(0, SrtParser.currentIndex(cues, 4_500L))
        assertEquals(1, SrtParser.currentIndex(cues, 4_501L))
        assertEquals(1, SrtParser.currentIndex(cues, 5_000L))
        assertEquals(0, SrtParser.currentIndex(cues, 0L))
        assertEquals(1, SrtParser.currentIndex(cues, 7_000L))
        assertEquals(1, SrtParser.nextIndex(cues, 0L))
        assertEquals(1, SrtParser.nextIndex(cues, 4_000L))
        assertEquals(0, SrtParser.previousIndex(cues, 4_501L))
        assertEquals(-1, SrtParser.previousIndex(cues, 1_000L))
        assertEquals(200L, SrtParser.offsetToAlign(5_200L, 5_000L))
        assertEquals("", SrtParser.fadedPreviousText(cues, 1_000L, includeChinese = true))
        assertEquals("First", SrtParser.fadedPreviousText(cues, 5_000L, includeChinese = false))
        assertEquals("First", SrtParser.fadedPreviousText(cues, 5_000L, includeChinese = false, chineseOnly = true))
    }

    @Test
    fun previousSwitchesToChineseOnly() {
        val srt = """
            1
            00:00:00,000 --> 00:00:08,000
            Hello world
            你好世界

            2
            00:00:10,000 --> 00:00:14,000
            Next line
            下一句
        """.trimIndent()
        val cues = SrtParser.parse(srt.toByteArray(StandardCharsets.UTF_8))
        assertEquals(
            "你好世界",
            SrtParser.fadedPreviousText(cues, 11_000L, includeChinese = false, chineseOnly = true)
        )
        assertEquals(
            "Hello world",
            SrtParser.fadedPreviousText(cues, 11_000L, includeChinese = false, chineseOnly = false)
        )
    }

    @Test
    fun rejectsFilesOverTwoMegabytes() {
        val bytes = ByteArray(SrtParser.MAX_BYTES + 1)
        assertThrows(SrtTooLargeException::class.java) {
            SrtParser.parse(bytes)
        }
    }
}
