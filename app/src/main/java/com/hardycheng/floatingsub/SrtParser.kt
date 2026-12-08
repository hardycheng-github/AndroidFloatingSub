package com.hardycheng.floatingsub

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

class SrtTooLargeException(message: String) : IllegalArgumentException(message)

object SrtParser {
    const val MAX_BYTES = 2 * 1024 * 1024

    private val timeLine = Regex(
        """(\d{1,3}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{1,3}):(\d{2}):(\d{2})[,.](\d{3})"""
    )
    private val indexLine = Regex("""\d+""")

    fun parse(bytes: ByteArray): List<SubtitleCue> {
        if (bytes.size > MAX_BYTES) {
            throw SrtTooLargeException("file too large")
        }
        val text = decode(bytes)
            .replace("\uFEFF", "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val cues = ArrayList<SubtitleCue>()
        for (block in text.split(Regex("\n{2,}"))) {
            parseBlock(block)?.let(cues::add)
        }
        cues.sortBy { it.startMs }
        return cues
    }

    fun findCue(cues: List<SubtitleCue>, positionMs: Long): SubtitleCue? {
        val index = currentIndex(cues, positionMs)
        return if (index < 0) null else cues[index]
    }

    fun fadedPreviousText(
        cues: List<SubtitleCue>,
        positionMs: Long,
        includeChinese: Boolean,
        chineseOnly: Boolean = false
    ): String {
        val index = currentIndex(cues, positionMs)
        if (index <= 0) {
            return ""
        }
        val cue = cues[index - 1]
        if (chineseOnly) {
            return if (cue.hasChinese()) cue.chinese else cue.english
        }
        val parts = ArrayList<String>()
        if (cue.english.isNotBlank()) {
            parts.add(cue.english)
        }
        if (includeChinese && cue.hasChinese()) {
            parts.add(cue.chinese)
        }
        return parts.joinToString("\n")
    }

    fun currentIndex(cues: List<SubtitleCue>, positionMs: Long): Int {
        if (cues.isEmpty()) {
            return -1
        }
        val inside = indexContaining(cues, positionMs)
        if (inside >= 0) {
            return inside
        }
        val previous = rightmostStartAtOrBefore(cues, positionMs)
        val next = previous + 1
        if (previous >= 0 && next <= cues.lastIndex) {
            val distPrevious = positionMs - cues[previous].endMs
            val distNext = cues[next].startMs - positionMs
            return if (distPrevious <= distNext) previous else next
        }
        if (previous < 0) {
            return 0
        }
        return cues.lastIndex
    }

    fun previousIndex(cues: List<SubtitleCue>, positionMs: Long): Int {
        val current = currentIndex(cues, positionMs)
        if (current > 0) {
            return current - 1
        }
        if (current == 0 || cues.isEmpty() || positionMs < cues.first().startMs) {
            return -1
        }
        return cues.lastIndex
    }

    fun nextIndex(cues: List<SubtitleCue>, positionMs: Long): Int {
        val current = currentIndex(cues, positionMs)
        if (current in 0 until cues.lastIndex) {
            return current + 1
        }
        if (current < 0 && cues.isNotEmpty() && positionMs < cues.first().startMs) {
            return 0
        }
        return -1
    }

    fun offsetToAlign(targetStartMs: Long, estimatedPositionMs: Long): Long {
        return targetStartMs - estimatedPositionMs
    }

    private fun indexContaining(cues: List<SubtitleCue>, positionMs: Long): Int {
        var index = rightmostStartAtOrBefore(cues, positionMs)
        while (index >= 0 && cues[index].startMs <= positionMs) {
            if (positionMs < cues[index].endMs) {
                return index
            }
            index--
        }
        return -1
    }

    private fun rightmostStartAtOrBefore(cues: List<SubtitleCue>, positionMs: Long): Int {
        var low = 0
        var high = cues.lastIndex
        var candidate = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].startMs <= positionMs) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return candidate
    }

    private fun parseBlock(block: String): SubtitleCue? {
        val lines = block.split('\n')
        var index = 0
        while (index < lines.size && lines[index].isBlank()) {
            index++
        }
        if (index >= lines.size) {
            return null
        }
        if (indexLine.matches(lines[index].trim())) {
            index++
        }
        if (index >= lines.size) {
            return null
        }
        val match = timeLine.matchEntire(lines[index].trim()) ?: return null
        val start = toMs(match.groupValues[1], match.groupValues[2], match.groupValues[3], match.groupValues[4])
        val end = toMs(match.groupValues[5], match.groupValues[6], match.groupValues[7], match.groupValues[8])
        if (end < start) {
            return null
        }
        val body = lines.drop(index + 1).dropLastWhile { it.isBlank() }
        return SubtitleCue(start, end, body)
    }

    private fun toMs(hour: String, minute: String, second: String, millis: String): Long {
        return ((hour.toLong() * 60 + minute.toLong()) * 60 + second.toLong()) * 1000 + millis.toLong()
    }

    private fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return decodeStrict(bytes.copyOfRange(3, bytes.size), StandardCharsets.UTF_8)
                ?: throw IllegalArgumentException("unreadable subtitle encoding")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return decodeStrict(bytes.copyOfRange(2, bytes.size), StandardCharsets.UTF_16LE)
                ?: throw IllegalArgumentException("unreadable subtitle encoding")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return decodeStrict(bytes.copyOfRange(2, bytes.size), StandardCharsets.UTF_16BE)
                ?: throw IllegalArgumentException("unreadable subtitle encoding")
        }
        return decodeStrict(bytes, StandardCharsets.UTF_8)
            ?: decodeStrict(bytes, Charset.forName("MS950"))
            ?: decodeStrict(bytes, StandardCharsets.UTF_16LE)
            ?: decodeStrict(bytes, StandardCharsets.UTF_16BE)
            ?: throw IllegalArgumentException("unreadable subtitle encoding")
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? {
        return try {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }
}
