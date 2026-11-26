// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// A paragraph found in the page's own text, ready to become an editable text box.
// x / firstBaseline are in the coordinates the paragraph was measured in (the page as
// displayed, y up, in points: see TextFlow.paragraph); widthPt 0 means a single line.
class Paragraph(
    val runs: List<DrawNode>,
    val text: String,
    val sizePt: Float,
    val argb: Int,
    val family: TextFamily,
    val bold: Boolean,
    val italic: Boolean,
    val lineHeight: Float,
    val x: Float,
    val firstBaseline: Float,
    val widthPt: Float,
    // True when every line but the last reaches the paragraph's right edge - the
    // visual signature of justified text, since PDF text runs carry no alignment
    // flag of their own to read this off directly.
    val justified: Boolean,
    // Each run's box in the same coordinates (node id -> bounds).
    val viewBounds: Map<Int, Bounds>,
    // How many lines the paragraph had on the page.
    val lineCount: Int = 1,
)

// Groups the page's text runs into lines and lines into a paragraph, so existing
// text can be re-typed with reflow. PDF has no paragraphs, so this is a heuristic:
// consecutive lines of the same size, left-aligned, evenly spaced, in the same
// column, ending at a short line or an indented one.
object TextFlow {

    // Why the last call to paragraph() returned null, for the message shown to the user.
    @Volatile
    var lastFailure: String = ""
        private set

    private fun fail(reason: String): Paragraph? {
        lastFailure = reason
        return null
    }

    private class Run(
        val node: DrawNode,
        val view: Bounds,
        val left: Float,
        val right: Float,
        val baseline: Float,
        val size: Float,
    )

    private class Line(val runs: List<Run>) {
        val left = runs.minOf { it.left }
        val right = runs.maxOf { it.right }
        val baseline = runs.map { it.baseline }.average().toFloat()
        val size = runs.first().size
        fun has(id: Int) = runs.any { it.node.id == id }
    }

    // toView maps a run's user-space box to the page as displayed (y up, points), so
    // text on a rotated page is still "horizontal" here. Null means "not a paragraph
    // this can reflow" and the caller falls back to editing the single run.
    fun paragraph(page: ParsedPage, runId: Int, toView: (Bounds) -> Bounds = { it }): Paragraph? {
        val all = page.leaves.asSequence()
            .filter { it.kind == NodeKind.TEXT }
            .flatMap { it.children.asSequence() }
            .filter { it.kind == NodeKind.TEXT && !it.text.isNullOrBlank() && it.bounds != null }
            .toList()
        val target = all.firstOrNull { it.id == runId } ?: return fail("no text here")
        if (target.undecoded) return fail("font has no Unicode map") // its text cannot be trusted
        val tb = target.bounds?.let(toView) ?: return fail("no text here")
        val size = tb.height
        if (size < 4f || size > 120f || tb.width < size * 0.2f) return fail("unusual text size")
        // vertical or tilted text has a box taller than it is wide
        if ((target.text?.trim()?.length ?: 0) >= 4 && tb.width < tb.height * 1.2f) return fail("vertical text")

        val runs = all.mapNotNull { n ->
            val b = n.bounds?.let(toView) ?: return@mapNotNull null
            if (abs(b.height - size) > 0.12f * size + 0.4f) return@mapNotNull null
            Run(n, b, b.minX, b.maxX, b.minY + 0.25f * b.height, b.height)
        }
        val lines = buildLines(runs, size)
        val start = lines.indexOfFirst { it.has(runId) }
        if (start < 0) return fail("line not found")

        // extend up and down through lines that continue the same column
        var pitch = 0f
        fun continues(a: Line, b: Line): Boolean { // b is the line below a
            val gap = a.baseline - b.baseline
            if (gap < 0.9f * size || gap > 2.1f * size) return false
            if (pitch > 0f && abs(gap - pitch) > 0.28f * pitch) return false
            return b.right > a.left && b.left < a.right + 2f * size
        }
        // The nearest line that really continues this one; lines of other columns on
        // the same baselines are not candidates.
        fun below(l: Line) = lines
            .filter { it.baseline < l.baseline - 0.5f * size && continues(l, it) && sameColumn(l, it, size) }
            .maxByOrNull { it.baseline }
        fun above(l: Line) = lines
            .filter { it.baseline > l.baseline + 0.5f * size && continues(it, l) && sameColumn(it, l, size) }
            .minByOrNull { it.baseline }

        val chain = ArrayList<Line>()
        chain.add(lines[start])
        while (true) {
            val next = below(chain.last()) ?: break
            if (pitch == 0f) pitch = chain.last().baseline - next.baseline
            chain.add(next)
        }
        while (true) {
            val prev = above(chain.first()) ?: break
            if (pitch == 0f) pitch = prev.baseline - chain.first().baseline
            chain.add(0, prev)
        }
        val first = chain.indexOfFirst { it.has(runId) }

        // Split the chain into paragraphs. A line ended early when the next line's first
        // word would have fitted on it; an indented line starts a new paragraph.
        val left = chain.minOf { it.left }
        val right = chain.maxOf { it.right }
        fun firstWordWidth(l: Line): Float {
            val r = l.runs.first()
            val t = r.node.text ?: return 0f
            val word = t.trimStart().takeWhile { !it.isWhitespace() }.length
            return (r.right - r.left) * word / max(1, t.length)
        }
        // a hyphenated word break always continues on the next line
        fun hyphenated(l: Line) = (l.runs.last().node.text ?: "").trimEnd().endsWith("-")
        fun endsEarly(i: Int) =
            i < chain.size - 1 && !hyphenated(chain[i]) &&
                    (right - chain[i].right) > firstWordWidth(chain[i + 1]) + 0.35f * size
        fun indented(l: Line) = l.left > left + 0.9f * size
        var from = first
        while (from > 0 && !endsEarly(from - 1) && !indented(chain[from])) from--
        var to = first
        while (to < chain.size - 1 && !endsEarly(to) && !indented(chain[to + 1])) to++
        val para = chain.subList(from, to + 1)

        return build(para, target, size, if (para.size > 1) pitchOf(para) else 0f)
    }

    private fun sameColumn(a: Line, b: Line, size: Float): Boolean =
        abs(a.left - b.left) < 3.5f * size

    private fun pitchOf(lines: List<Line>): Float {
        val gaps = lines.zipWithNext { a, b -> a.baseline - b.baseline }.sorted()
        return gaps[gaps.size / 2]
    }

    private fun buildLines(runs: List<Run>, size: Float): List<Line> {
        val lines = ArrayList<Line>()
        val sorted = runs.sortedByDescending { it.baseline }
        var i = 0
        while (i < sorted.size) {
            val row = ArrayList<Run>()
            val base = sorted[i].baseline
            while (i < sorted.size && abs(sorted[i].baseline - base) < 0.3f * size) row.add(sorted[i++])
            row.sortBy { it.left }
            // a wide gap (over one em) on one baseline is a column break, not a space
            var seg = ArrayList<Run>()
            for (r in row) {
                if (seg.isNotEmpty() && r.left - seg.last().right > 1.0f * size) {
                    lines.add(Line(seg))
                    seg = ArrayList()
                }
                seg.add(r)
            }
            if (seg.isNotEmpty()) lines.add(Line(seg))
        }
        return lines
    }

    private fun lineText(line: Line, size: Float): String {
        val sb = StringBuilder()
        var prevRight = Float.NaN
        for (r in line.runs) {
            val t = r.node.text ?: ""
            if (sb.isNotEmpty() && !prevRight.isNaN() && r.left - prevRight > 0.12f * size &&
                !sb.endsWith(" ") && !t.startsWith(" ")
            ) sb.append(' ')
            sb.append(t)
            prevRight = r.right
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun build(lines: List<Line>, target: DrawNode, size: Float, pitch: Float): Paragraph {
        val sb = StringBuilder()
        for ((i, l) in lines.withIndex()) {
            val t = lineText(l, size)
            if (i > 0) {
                // "exam-" + "ple" -> "example"; any other break becomes a space
                if (sb.length >= 2 && sb.last() == '-' && sb[sb.length - 2].isLetter() && t.firstOrNull()?.isLowerCase() == true) {
                    sb.setLength(sb.length - 1)
                } else {
                    sb.append(' ')
                }
            }
            sb.append(t)
        }
        val left = lines.minOf { it.left }
        val right = lines.maxOf { it.right }
        // one style for the whole box: whichever covers the most characters
        val allRuns = lines.flatMap { it.runs }
        val styleWeight = HashMap<Triple<TextFamily, Boolean, Boolean>, Int>()
        val colorWeight = HashMap<Int, Int>()
        for (r in allRuns) {
            val n = (r.node.text ?: "").length
            styleWeight.merge(styleOf(r.node.font), n, Int::plus)
            colorWeight.merge(r.node.colorArgb ?: 0xFF000000.toInt(), n, Int::plus)
        }
        val style = styleWeight.maxByOrNull { it.value }?.key ?: styleOf(target.font)
        val color = colorWeight.maxByOrNull { it.value }?.key ?: (target.colorArgb ?: 0xFF000000.toInt())
        val lineHeight = if (pitch > 0f) (pitch / size).coerceIn(0.9f, 2.2f) else TextBoxBaker.DEFAULT_LINE_HEIGHT
        // Every line but the last reaching the paragraph's right margin (within a
        // fraction of the font size, to allow for normal word-wrap slack) means the
        // original was justified rather than ragged-right.
        // A paragraph's right edge is defined by its own longest line, so with only two
        // lines the first one always "reaches" it (a two-line heading would be taken for
        // justified text). At least two full lines are needed to tell flush from ragged,
        // and the slack is kept tight.
        val body = lines.dropLast(1)
        val bodyRight = body.maxOfOrNull { it.right } ?: right
        val justified = lines.size >= 3 && body.all { bodyRight - it.right < 0.06f * size && right - it.right < 0.06f * size }
        return Paragraph(
            runs = lines.flatMap { l -> l.runs.map { it.node } },
            text = sb.toString(),
            sizePt = size,
            argb = color,
            family = style.first,
            bold = style.second,
            italic = style.third,
            lineHeight = lineHeight,
            x = left,
            firstBaseline = lines.first().baseline,
            // a little slack so the substitute font does not re-wrap the last word
            widthPt = if (lines.size > 1) (right - left) * 1.03f + 1f else 0f,
            justified = justified,
            viewBounds = allRuns.associate { it.node.id to it.view },
            lineCount = lines.size,
        )
    }

    // Closest bundled Liberation face for the original font.
    fun styleOf(font: PDFont?): Triple<TextFamily, Boolean, Boolean> {
        val name = (font?.name ?: "").lowercase()
        val desc = font?.fontDescriptor
        val bold = listOf("bold", "black", "heavy", "semibold", "demi").any { name.contains(it) } ||
                desc?.isForceBold == true || (desc?.fontWeight ?: 0f) >= 600f
        val italic = name.contains("italic") || name.contains("oblique") || desc?.isItalic == true
        val mono = listOf("mono", "courier", "consolas", "menlo", "typewriter", "lucidaconsole").any { name.contains(it) } ||
                desc?.isFixedPitch == true
        val serifNames = listOf(
            "times", "georgia", "garamond", "palatino", "cambria", "minion", "bookman", "century",
            "caladea", "roman", "serif",
        )
        val serif = !mono && ((serifNames.any { name.contains(it) } && !name.contains("sans")) || desc?.isSerif == true)
        return Triple(if (mono) TextFamily.MONO else if (serif) TextFamily.SERIF else TextFamily.SANS, bold, italic)
    }

    // The page tokens with the paragraph's text taken out, everything else untouched.
    // A run that a later run relies on for its starting position is replaced by a TJ
    // adjustment of the same width instead of being dropped; ' and " keep their line move.
    fun remove(tokens: List<Any>, para: Paragraph): List<Any> {
        val removed = para.runs.map { it.startIndex to it.endIndex }
        val removedStarts = removed.map { it.first }.toSet()
        val drop = BooleanArray(tokens.size)
        val replace = HashMap<Int, List<Any>>() // start index -> replacement tokens
        for (run in para.runs) {
            val b = para.viewBounds[run.id] ?: run.bounds
            val op = (tokens.getOrNull(run.endIndex) as? Operator)?.name
            for (i in run.startIndex..run.endIndex) if (i < drop.size) drop[i] = true
            if (op == "'" || op == "\"") {
                replace[run.startIndex] = listOf(Operator.getOperator("T*"))
            } else if (b != null && b.height > 0f && nextShowNeedsAdvance(tokens, run.endIndex, removedStarts)) {
                val adjust = -b.width / b.height * 1000f
                val arr = COSArray()
                arr.add(COSFloat(adjust))
                replace[run.startIndex] = listOf(arr, Operator.getOperator("TJ"))
            }
        }
        val out = ArrayList<Any>(tokens.size)
        for (i in tokens.indices) {
            replace[i]?.let { out.addAll(it) }
            if (!drop[i]) out.add(tokens[i])
        }
        return out
    }

    // Is the next thing in the text object a show operator that continues from where
    // this run ended (no Td / Tm / T* in between) and is not itself being removed?
    private fun nextShowNeedsAdvance(tokens: List<Any>, after: Int, removedStarts: Set<Int>): Boolean {
        var i = after + 1
        var operandsStart = i
        while (i < tokens.size) {
            val t = tokens[i]
            if (t is Operator) {
                when (t.name) {
                    "Td", "TD", "Tm", "T*", "'", "\"", "ET", "BT" -> return false
                    "Tj", "TJ" -> return operandsStart !in removedStarts
                }
                operandsStart = i + 1
            }
            i++
        }
        return false
    }
}