// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlin.math.abs
import kotlin.math.hypot

// One occurrence of the searched text. A phrase that wraps onto a second line gets one
// rectangle per line. Rectangles are axis-aligned boxes in PDF user space (the same space
// PageTransform maps to pixels), so they also work on rotated pages and vertical text.
class SearchHit(val page: Int, val rects: List<Bounds>)

object TextSearch {

    // Fractions of the font size below / above the baseline used for the highlight box.
    private const val DESCENT = 0.22f
    private const val ASCENT = 0.82f

    // Every match of `query` (case-insensitive, runs of whitespace match each other),
    // in reading order, page by page. Blocking: call it off the main thread.
    fun find(doc: PDDocument, query: String): List<SearchHit> {
        val needle = query.trim().replace(Regex("\\s+"), " ")
        if (needle.isEmpty()) return emptyList()
        val hits = ArrayList<SearchHit>()
        for (pageIndex in 0 until doc.numberOfPages) {
            val crop = doc.getPage(pageIndex).cropBox
            val collector = PageCollector(crop.lowerLeftX, crop.lowerLeftY)
            try {
                collector.startPage = pageIndex + 1
                collector.endPage = pageIndex + 1
                collector.getText(doc)
            } catch (_: Exception) {
                continue
            }
            val hay = collector.text.toString()
            var from = 0
            while (true) {
                val at = hay.indexOf(needle, from, ignoreCase = true)
                if (at < 0) break
                val rects = mergePerLine(collector.glyphs, at, at + needle.length)
                if (rects.isNotEmpty()) hits.add(SearchHit(pageIndex, rects))
                from = at + needle.length
            }
        }
        return hits
    }

    // A glyph's box in user space plus what is needed to tell which line it sits on.
    private class GlyphBox(val box: Bounds, val horizontal: Boolean, val cross: Float, val size: Float)

    // Collects the page text with one (nullable) box per character, so a match found in
    // the string can be traced back to where it was drawn.
    private class PageCollector(private val cropX: Float, private val cropY: Float) : PDFTextStripper() {
        val text = StringBuilder()
        val glyphs = ArrayList<GlyphBox?>()

        init {
            sortByPosition = true
        }

        private fun separator() {
            if (text.isNotEmpty() && text.last() != ' ') {
                text.append(' ')
                glyphs.add(null)
            }
        }

        override fun writeString(string: String?, textPositions: MutableList<TextPosition>?) {
            if (textPositions == null) return
            for (tp in textPositions) {
                val u = tp.unicode ?: continue
                val box = boxOf(tp)
                for (ch in u) {
                    if (ch.isWhitespace()) {
                        separator()
                    } else {
                        text.append(ch)
                        glyphs.add(box)
                    }
                }
            }
        }

        override fun writeWordSeparator() = separator()
        override fun writeLineSeparator() = separator()
        override fun writeParagraphSeparator() = separator()
        override fun writePageStart() = Unit
        override fun writePageEnd() = Unit

        // Built from the glyph's own text matrix, so rotated and vertical text come out
        // right (TextPosition's x/y are in display space instead). The matrix is relative
        // to the crop box's lower-left corner, which is added back here.
        private fun boxOf(tp: TextPosition): GlyphBox? {
            val m = tp.textMatrix ?: return null
            val a = m.getValue(0, 0)
            val b = m.getValue(0, 1)
            val c = m.getValue(1, 0)
            val d = m.getValue(1, 1)
            val lenU = hypot(a, b)
            val lenV = hypot(c, d)
            if (lenU < 1e-6f || lenV < 1e-6f) return null
            val ux = a / lenU
            val uy = b / lenU
            val vx = c / lenV // "up" from the baseline
            val vy = d / lenV
            val size = tp.fontSizeInPt.takeIf { it > 0f } ?: lenV
            val adv = advanceOf(tp, size)
            val ox = m.getValue(2, 0) + cropX
            val oy = m.getValue(2, 1) + cropY
            val xs = floatArrayOf(
                ox - vx * size * DESCENT,
                ox + ux * adv - vx * size * DESCENT,
                ox + ux * adv + vx * size * ASCENT,
                ox + vx * size * ASCENT,
            )
            val ys = floatArrayOf(
                oy - vy * size * DESCENT,
                oy + uy * adv - vy * size * DESCENT,
                oy + uy * adv + vy * size * ASCENT,
                oy + vy * size * ASCENT,
            )
            val box = Bounds(xs.min(), ys.min(), xs.max(), ys.max())
            val horizontal = abs(uy) <= abs(ux)
            return GlyphBox(box, horizontal, if (horizontal) oy else ox, size)
        }

        // Distance the glyph advances along the baseline, in points.
        private fun advanceOf(tp: TextPosition, size: Float): Float {
            val codes = tp.characterCodes
            val font = tp.font
            if (font != null && codes != null && codes.isNotEmpty()) {
                try {
                    var w = 0f
                    for (code in codes) w += font.getWidth(code)
                    if (w > 0f) return w / 1000f * size
                } catch (_: Exception) {
                    // fall back to the width the stripper reports
                }
            }
            return tp.width.takeIf { it > 0f } ?: (size * 0.5f)
        }
    }

    // Boxes for characters [start, end) of the collected text, merged into one box per line.
    private fun mergePerLine(glyphs: List<GlyphBox?>, start: Int, end: Int): List<Bounds> {
        val out = ArrayList<Bounds>()
        var current: Bounds? = null
        var horizontal = true
        var line = 0f
        for (i in start until minOf(end, glyphs.size)) {
            val g = glyphs[i] ?: continue
            val b = g.box
            val cur = current
            if (cur != null && g.horizontal == horizontal && abs(g.cross - line) < g.size * 0.6f) {
                cur.include(b.minX, b.minY)
                cur.include(b.maxX, b.maxY)
            } else {
                if (cur != null) out.add(cur)
                current = Bounds(b.minX, b.minY, b.maxX, b.maxY)
                horizontal = g.horizontal
                line = g.cross
            }
        }
        current?.let { out.add(it) }
        return out
    }
}
