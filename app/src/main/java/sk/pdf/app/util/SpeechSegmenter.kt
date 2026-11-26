// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.graphics.RectF
import com.tom_roush.pdfbox.text.TextPosition
import java.text.Normalizer

/**
 * One word of a [SpeechSentence]. [start]/[end] are character offsets inside [SpeechSentence.text]
 * (the same offsets the TTS engine reports in onRangeStart).
 * [rects] are in bitmap pixels (same space as SearchMatch.rects); top/bottomFrac are 0..1 of page height.
 */
data class SpeechWord(
    val start: Int,
    val end: Int,
    val rects: List<RectF>,
    val topFrac: Float,
    val bottomFrac: Float
)

/** One sentence read aloud by TTS, with its position on the page and its words. */
data class SpeechSentence(
    val text: String,
    val rects: List<RectF>,
    val topFrac: Float,
    val bottomFrac: Float,
    val words: List<SpeechWord>
)

/**
 * Splits extracted page text into sentences/words and maps them back to the PDFBox
 * [TextPosition]s they came from, so the viewer can highlight what is being read.
 */
object SpeechSegmenter {

    private const val MIN_SENTENCE_LEN = 25
    private val SENTENCE_END = Regex("(?<=[.!?…:;])\\s+")

    private class Alignment(val map: IntArray, val flat: String, val flatPos: IntArray)

    fun segment(
        text: String,
        positions: List<TextPosition>,
        renderScale: Float,
        maxLen: Int
    ): List<SpeechSentence> {
        if (text.isBlank()) return emptyList()

        val al = align(text, positions)
        // nwBefore[i] = number of non-whitespace chars in text[0 until i]
        val nwBefore = IntArray(text.length + 1)
        for (i in text.indices) nwBefore[i + 1] = nwBefore[i] + if (text[i].isWhitespace()) 0 else 1

        val pageHeightPx = (positions.firstOrNull()?.pageHeight ?: 0f) * renderScale
        val result = ArrayList<SpeechSentence>()

        fun frac(rects: List<RectF>, top: Boolean): Float {
            if (rects.isEmpty() || pageHeightPx <= 0f) return 0f
            return (if (top) rects.minOf { it.top } else rects.maxOf { it.bottom }) / pageHeightPx
        }

        fun emit(start: Int, end: Int) {
            // Build the spoken string and remember which source char each spoken char came from.
            val sb = StringBuilder()
            val src = ArrayList<Int>()
            var pendingSpace = false
            var i = start
            while (i < end) {
                val c = text[i]
                if (c == '-' && i + 2 < end && text[i + 1] == '\n' && text[i + 2].isLowerCase()) {
                    i += 2            // word hyphenated across lines: re-join it
                    continue
                }
                if (c.isWhitespace()) {
                    if (sb.isNotEmpty()) pendingSpace = true
                    i++
                    continue
                }
                if (pendingSpace) {
                    sb.append(' '); src.add(-1)
                    pendingSpace = false
                }
                sb.append(c); src.add(i)
                i++
            }
            val spoken = sb.toString()
            if (spoken.isEmpty()) return

            // --- words ---
            val words = ArrayList<SpeechWord>()
            var sMin = Int.MAX_VALUE
            var sMax = -1
            var w = 0
            while (w < spoken.length) {
                if (spoken[w] == ' ') { w++; continue }
                var e = w
                while (e < spoken.length && spoken[e] != ' ') e++
                var minPos = Int.MAX_VALUE
                var maxPos = -1
                for (k in w until e) {
                    val p = al.map[nwBefore[src[k]]]
                    if (p >= 0) {
                        if (p < minPos) minPos = p
                        if (p > maxPos) maxPos = p
                    }
                }
                var rects = emptyList<RectF>()
                if (maxPos >= 0) {
                    if (minPos < sMin) sMin = minPos
                    if (maxPos > sMax) sMax = maxPos
                    if (maxPos - minPos <= (e - w) * 2 + 5) rects = buildRects(positions, minPos, maxPos + 1, renderScale)
                }
                words += SpeechWord(w, e, rects, frac(rects, true), frac(rects, false))
                w = e
            }

            // --- sentence rects (fallback highlight when no per-word callbacks arrive) ---
            var sRects = emptyList<RectF>()
            if (sMax >= 0 && sMax - sMin <= spoken.length * 2 + 50) {
                sRects = buildRects(positions, sMin, sMax + 1, renderScale)
            } else {
                // Second chance: find the whole sentence in the flattened position text.
                val norm = spoken.filter { it != ' ' }
                val at = if (norm.length >= 8) al.flat.indexOf(norm) else -1
                if (at >= 0) {
                    sRects = buildRects(positions, al.flatPos[at], al.flatPos[at + norm.length - 1] + 1, renderScale)
                }
            }
            val sTop = frac(sRects, true)
            val sBottom = frac(sRects, false)

            if (spoken.length <= maxLen) {
                result += SpeechSentence(spoken, sRects, sTop, sBottom, words)
            } else {
                var ps = 0
                while (ps < spoken.length) {
                    val pe = minOf(ps + maxLen, spoken.length)
                    val partWords = words
                        .filter { it.start >= ps && it.end <= pe }
                        .map { it.copy(start = it.start - ps, end = it.end - ps) }
                    result += SpeechSentence(spoken.substring(ps, pe), sRects, sTop, sBottom, partWords)
                    ps = pe
                }
            }
        }

        var start = 0
        for (m in SENTENCE_END.findAll(text)) {
            // Too-short fragments ("1.", "Fig.") are merged with what follows.
            if (m.range.first - start >= MIN_SENTENCE_LEN) {
                emit(start, m.range.first)
                start = m.range.last + 1
            }
        }
        if (start < text.length) emit(start, text.length)
        return result
    }

    /**
     * For every non-whitespace char of [text] finds the index of the TextPosition it was
     * extracted from (-1 when unknown). Greedy walk with re-sync, so it survives small
     * differences (ligatures, dropped duplicates, text order != content-stream order).
     */
    private fun align(text: String, positions: List<TextPosition>): Alignment {
        val flat = StringBuilder()
        val flatPosList = ArrayList<Int>()
        positions.forEachIndexed { i, tp ->
            val raw = tp.unicode ?: ""
            val u = if (raw.all { it.code < 128 }) raw else Normalizer.normalize(raw, Normalizer.Form.NFKC)
            for (c in u) if (!c.isWhitespace()) {
                flat.append(c)
                flatPosList.add(i)
            }
        }
        val flatStr = flat.toString()
        val flatPos = flatPosList.toIntArray()
        val norm = text.filter { !it.isWhitespace() }
        val map = IntArray(norm.length) { -1 }

        var i = 0
        var j = 0
        while (i < norm.length && j < flatStr.length) {
            if (norm[i] == flatStr[j]) {
                map[i] = flatPos[j]
                i++; j++
                continue
            }
            val probe = norm.substring(i, minOf(i + 8, norm.length))
            val fwd = flatStr.indexOf(probe, j)
            val back = flatStr.lastIndexOf(probe, j)
            val target = when {
                fwd != -1 && fwd - j <= 400 -> fwd
                back != -1 && j - back <= 400 -> back
                probe.length >= 8 -> flatStr.indexOf(probe)
                else -> -1
            }
            if (target != -1) j = target else i++
        }
        return Alignment(map, flatStr, flatPos)
    }

    private fun buildRects(
        positions: List<TextPosition>,
        from: Int,
        toExclusive: Int,
        scale: Float
    ): List<RectF> {
        val lines = mutableListOf<MutableList<TextPosition>>()
        for (tp in positions.subList(from, toExclusive)) {
            val line = lines.find { Math.abs(it.first().yDirAdj - tp.yDirAdj) < 4f }
            if (line != null) line.add(tp) else lines.add(mutableListOf(tp))
        }
        return lines.map { line ->
            RectF(
                line.minOf { it.xDirAdj } * scale,
                line.minOf { it.yDirAdj - it.heightDir } * scale,
                line.maxOf { it.xDirAdj + it.widthDirAdj } * scale,
                line.maxOf { it.yDirAdj + it.heightDir * 0.2f } * scale
            )
        }
    }
}
