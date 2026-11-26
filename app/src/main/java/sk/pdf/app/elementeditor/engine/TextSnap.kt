// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// One bar the highlighter lays over a piece of a text line, in bitmap pixels (y down):
// from x0 to x1, centred on y, `height` tall. It is drawn as a round-capped stroke, so
// the stroke's own end points are inset by height / 2 (see strokeEnds).
class HighlightSpan(val x0: Float, val x1: Float, val y: Float, val height: Float) {
    // End points of the centre line such that the round caps end exactly at x0 / x1.
    fun strokeEnds(): FloatArray {
        val inset = height / 2f
        return if (x1 - x0 > height) floatArrayOf(x0 + inset, y, x1 - inset, y)
        else floatArrayOf((x0 + x1) / 2f, y, (x0 + x1) / 2f, y)
    }
}

// Turns a finger drag into text-selection-like highlighting: the bar snaps to the lines of
// text under the finger instead of following it. Drag along a line to mark part of it; drag
// down across lines to mark from the start point to the end point, the way a text selection
// runs. Returns nothing when the finger never touched text, so the caller can fall back to
// a freehand bar (scans, images).
object TextSnap {

    private class Seg(var l: Float, var r: Float)

    private class Line(var top: Float, var bottom: Float) {
        val segs = ArrayList<Seg>()
        val h: Float get() = bottom - top
        val cy: Float get() = (top + bottom) / 2f
    }

    // Highlighter bar height as a multiple of the line box; a little taller than the glyph
    // box so ascenders are covered.
    private const val BAR_SCALE = 1.12f

    // Runs closer than this (fraction of the line height) are one stretch of text: word
    // gaps are bridged, column gutters are not.
    private const val BRIDGE_GAP = 0.6f

    fun spans(path: List<Vec>, runs: List<PxBox>): List<HighlightSpan> {
        if (path.isEmpty() || runs.isEmpty()) return emptyList()
        val lines = buildLines(runs)
        if (lines.isEmpty()) return emptyList()

        // Which line each point of the drag touches (null = none).
        val hits = path.map { lineIndexAt(lines, it.y) }
        val first = hits.indexOfFirst { it != null }
        if (first < 0) return emptyList()
        val last = hits.indexOfLast { it != null }
        val startLine = hits[first]!!
        val endLine = hits[last]!!
        val startX = path[first].x
        val endX = path[last].x

        val out = ArrayList<HighlightSpan>()
        if (startLine == endLine) {
            var lo = Float.MAX_VALUE
            var hi = -Float.MAX_VALUE
            for (i in path.indices) {
                if (hits[i] == startLine) {
                    lo = min(lo, path[i].x)
                    hi = max(hi, path[i].x)
                }
            }
            val line = lines[startLine]
            for (seg in line.segs) addClipped(out, line, seg, lo, hi)
            return out
        }

        // Several lines: from the start point on the upper line to the end point on the
        // lower one. Only the columns the two ends are in take part.
        val upper = if (startLine < endLine) startLine else endLine
        val lower = if (startLine < endLine) endLine else startLine
        val upperX = if (startLine < endLine) startX else endX
        val lowerX = if (startLine < endLine) endX else startX
        val upperSeg = segAt(lines[upper], upperX)
        val lowerSeg = segAt(lines[lower], lowerX)
        val bandL = min(upperSeg.l, lowerSeg.l)
        val bandR = max(upperSeg.r, lowerSeg.r)
        for (i in upper..lower) {
            val line = lines[i]
            val from = if (i == upper) upperX else -Float.MAX_VALUE
            val to = if (i == lower) lowerX else Float.MAX_VALUE
            for (seg in line.segs) {
                if (seg.r < bandL || seg.l > bandR) continue
                addClipped(out, line, seg, from, to)
            }
        }
        return out
    }

    private fun addClipped(out: MutableList<HighlightSpan>, line: Line, seg: Seg, from: Float, to: Float) {
        val a = max(seg.l, from)
        val b = min(seg.r, to)
        if (b - a < 1f) return
        out.add(HighlightSpan(a, b, line.cy, line.h * BAR_SCALE))
    }

    // The stretch of the line the x position is in, or the nearest one.
    private fun segAt(line: Line, x: Float): Seg {
        var best = line.segs[0]
        var bestD = Float.MAX_VALUE
        for (s in line.segs) {
            val d = if (x < s.l) s.l - x else if (x > s.r) x - s.r else 0f
            if (d < bestD) {
                bestD = d
                best = s
            }
        }
        return best
    }

    private fun lineIndexAt(lines: List<Line>, y: Float): Int? {
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in lines.indices) {
            val d = abs(y - lines[i].cy)
            if (d <= lines[i].h * 0.9f && d < bestD) {
                bestD = d
                best = i
            }
        }
        return if (best < 0) null else best
    }

    // Groups runs into lines by vertical overlap, top to bottom, and merges the runs of a
    // line into stretches (segments) separated only by real gaps.
    private fun buildLines(runs: List<PxBox>): List<Line> {
        val sorted = runs.filter { it.width > 0f && it.height > 0f }.sortedBy { it.cy }
        val lines = ArrayList<Line>()
        val members = ArrayList<MutableList<PxBox>>()
        for (r in sorted) {
            var placed = false
            for (i in lines.indices.reversed()) {
                val ln = lines[i]
                val overlap = min(ln.bottom, r.b) - max(ln.top, r.t)
                if (overlap >= 0.5f * min(ln.h, r.height)) {
                    ln.top = min(ln.top, r.t)
                    ln.bottom = max(ln.bottom, r.b)
                    members[i].add(r)
                    placed = true
                    break
                }
                // Lines are visited nearest-first; once a line ends well above the run,
                // earlier ones do too.
                if (ln.bottom < r.t) break
            }
            if (!placed) {
                lines.add(Line(r.t, r.b))
                members.add(mutableListOf(r))
            }
        }
        for (i in lines.indices) {
            val ln = lines[i]
            val byX = members[i].sortedBy { it.l }
            var cur: Seg? = null
            for (r in byX) {
                val c = cur
                if (c != null && r.l - c.r <= ln.h * BRIDGE_GAP) {
                    c.r = max(c.r, r.r)
                } else {
                    cur = Seg(r.l, r.r)
                    ln.segs.add(cur)
                }
            }
        }
        // sorted by cy, but a merged line can move; keep top-to-bottom order
        val order = lines.indices.sortedBy { lines[it].cy }
        return order.map { lines[it] }
    }
}
