// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import kotlin.math.abs

enum class TextFamily(val label: String) {
    SANS("Sans"),
    SERIF("Serif"),
    MONO("Mono"),
}

// Everything needed to lay a text box out again. It is stored inside the content
// stream next to the text (see TextBoxBaker.append), so a box stays fully editable
// after saving and reopening.
//
// (x, topY) is the box's top-left corner as the user sees it, in PDF user space;
// widthPt 0 means "as wide as the longest line", otherwise lines wrap to that width.
class TextBoxSpec(
    val id: String,
    val text: String,
    val family: TextFamily,
    val bold: Boolean,
    val italic: Boolean,
    val sizePt: Float,
    val argb: Int,
    val align: Int, // 0 left, 1 center, 2 right, 3 justify
    val widthPt: Float,
    val x: Float,
    val topY: Float,
    val rotationDeg: Int,
    // Line pitch as a multiple of the font size (converted paragraphs keep their own).
    val lineHeight: Float = TextBoxBaker.DEFAULT_LINE_HEIGHT,
    // A specific font from FontLibrary ("" = just the generic family above). Boxes saved
    // before the font picker existed have none and keep resolving through the family.
    val fontKey: String = "",
    // Drawn with the highlighter's translucent blend (watermarks), so the page stays readable.
    val translucent: Boolean = false,
) {
    fun moved(dx: Float, dy: Float) = TextBoxSpec(
        id, text, family, bold, italic, sizePt, argb, align, widthPt, x + dx, topY + dy, rotationDeg, lineHeight,
        fontKey, translucent,
    )

    // Same text laid out to a new width with its top-left corner at (newX, newTopY).
    fun resized(newX: Float, newTopY: Float, newWidthPt: Float) = TextBoxSpec(
        id, text, family, bold, italic, sizePt, argb, align, newWidthPt, newX, newTopY, rotationDeg, lineHeight,
        fontKey, translucent,
    )

    // A copy that is a different box (its own id), shifted by (dx, dy).
    fun duplicated(newId: String, dx: Float, dy: Float) = TextBoxSpec(
        newId, text, family, bold, italic, sizePt, argb, align, widthPt, x + dx, topY + dy, rotationDeg, lineHeight,
        fontKey, translucent,
    )
}

// Text boxes are baked as
//   q /InkSolid gs r g b rg  /TextBox <<meta>> BDC  BT ... ET  EMC  Q
// so they are ordinary BT..ET text objects to every other reader, while the BDC
// property list carries the source text and layout for re-editing.
object TextBoxBaker {

    private const val TAG = "TextBox"
    const val DEFAULT_LINE_HEIGHT = 1.15f

    // Distance from the top of a line box to its baseline, as a fraction of the size.
    fun ascentOf(font: PDFont): Float =
        font.fontDescriptor?.ascent?.let { abs(it) / 1000f }?.takeIf { it > 0f } ?: 0.9f

    // A wrapped line, plus whether it is the last line of its paragraph - the line
    // that justified text always leaves ragged, same as everywhere else.
    data class WrappedLine(val text: String, val paragraphEnd: Boolean)

    fun layout(text: String, font: PDFont, size: Float, widthPt: Float): List<WrappedLine> {
        val out = ArrayList<WrappedLine>()
        for (paragraph in text.split('\n')) {
            if (widthPt <= 0f || paragraph.isEmpty()) {
                out.add(WrappedLine(paragraph, true))
                continue
            }
            val paraLines = ArrayList<String>()
            var line = ""
            for (word in paragraph.split(' ')) {
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (line.isNotEmpty() && lineWidth(font, candidate, size) > widthPt) {
                    paraLines.add(line)
                    line = word
                } else {
                    line = candidate
                }
            }
            paraLines.add(line)
            paraLines.forEachIndexed { i, l -> out.add(WrappedLine(l, i == paraLines.lastIndex)) }
        }
        return out
    }

    private fun lineWidth(font: PDFont, s: String, size: Float): Float =
        font.getStringWidth(s) / 1000f * size

    // Throws when the font cannot encode the text.
    fun append(page: PDPage, tokens: List<Any>, spec: TextBoxSpec, font: PDFont): InkBaker.Result {
        val lines = layout(spec.text, font, spec.sizePt, spec.widthPt)
        val encoded = lines.map { font.encode(it.text) }
        val widths = lines.map { lineWidth(font, it.text, spec.sizePt) }
        val boxWidth = if (spec.widthPt > 0f) spec.widthPt else (widths.maxOrNull() ?: 0f)
        fun offset(i: Int): Float = when (spec.align) {
            1 -> (boxWidth - widths[i]) / 2f
            2 -> boxWidth - widths[i]
            else -> 0f // left, and justify's own lines always start flush left
        }
        // A justified, non-final line: the leftover width to spread across its word
        // gaps (there is one gap per space already in the line). The embedded fonts
        // here are always PDType0Font (composite, 2-byte codes) - see TextFonts.load -
        // and per the PDF spec Tw (word spacing) has no effect on multi-byte codes, so
        // the extra space is added glyph-by-glyph via a TJ array instead: each word
        // keeps its own trailing space (its normal advance is unaffected), followed by
        // a numeric adjustment that pushes the next word right by the line's share of
        // the leftover width.
        fun justifyGap(i: Int): Float? {
            if (spec.align != 3 || lines[i].paragraphEnd) return null
            val words = lines[i].text.split(' ').filter { it.isNotEmpty() }
            if (words.size < 2) return null
            val extra = boxWidth - widths[i]
            return extra.takeIf { it > 0.01f }?.div(words.size - 1)
        }

        val res = InkBaker.resourcesOf(page)
        val gsName = if (spec.translucent) InkBaker.GS_HIGHLIGHT else InkBaker.GS_SOLID
        if (spec.translucent) InkBaker.ensureGs(res, InkBaker.GS_HIGHLIGHT, InkBaker.HIGHLIGHT_ALPHA, "Multiply")
        else InkBaker.ensureGs(res, InkBaker.GS_SOLID, 1f, "Normal")
        val fontName = ElementEditor.ensureFontResource(res, font)

        // First baseline: the font's ascent below the top edge, so the glyphs' tops
        // touch the box top the way they do in the editor's text field.
        val ascent = ascentOf(font)
        val rot = ((spec.rotationDeg % 360) + 360) % 360
        val a = Math.toRadians(rot.toDouble())
        val c = Math.cos(a).toFloat()
        val s = Math.sin(a).toFloat()
        val ox = offset(0)
        val oy = -ascent * spec.sizePt
        val bx = spec.x + ox * c - oy * s
        val by = spec.topY + ox * s + oy * c

        val out = InkBaker.openTokens(tokens, 40 + lines.size * 5)
        out.add(InkBaker.op("q"))
        out.add(COSName.getPDFName(gsName)); out.add(InkBaker.op("gs"))
        InkBaker.addRgb(out, spec.argb, "rg")
        out.add(COSName.getPDFName(TAG)); out.add(meta(spec)); out.add(InkBaker.op("BDC"))
        out.add(InkBaker.op("BT"))
        out.add(fontName); out.add(COSFloat(spec.sizePt)); out.add(InkBaker.op("Tf"))
        if (rot == 0) {
            out.add(COSFloat(bx)); out.add(COSFloat(by)); out.add(InkBaker.op("Td"))
        } else {
            out.add(COSFloat(c)); out.add(COSFloat(s)); out.add(COSFloat(-s)); out.add(COSFloat(c))
            out.add(COSFloat(bx)); out.add(COSFloat(by)); out.add(InkBaker.op("Tm"))
        }
        for (i in encoded.indices) {
            if (i > 0) {
                // relative to the previous line's start, in the (rotated) text space
                out.add(COSFloat(offset(i) - offset(i - 1)))
                out.add(COSFloat(-spec.lineHeight * spec.sizePt))
                out.add(InkBaker.op("Td"))
            }
            val gap = justifyGap(i)
            if (gap == null) {
                out.add(COSString(encoded[i])); out.add(InkBaker.op("Tj"))
            } else {
                // TJ numbers are subtracted from the advance, in thousandths of a unit
                // of text space at the current font size - a negative number therefore
                // adds space rather than kerning glyphs together.
                val adjust = -(gap / spec.sizePt * 1000f)
                val words = lines[i].text.split(' ').filter { it.isNotEmpty() }
                val arr = COSArray()
                for ((wi, w) in words.withIndex()) {
                    val piece = if (wi < words.lastIndex) "$w " else w
                    arr.add(COSString(font.encode(piece)))
                    if (wi < words.lastIndex) arr.add(COSFloat(adjust))
                }
                out.add(arr); out.add(InkBaker.op("TJ"))
            }
        }
        out.add(InkBaker.op("ET"))
        out.add(InkBaker.op("EMC"))
        out.add(InkBaker.op("Q"))
        return InkBaker.Result(out, true)
    }

    private fun meta(spec: TextBoxSpec): COSDictionary {
        val d = COSDictionary()
        d.setString("ID", spec.id)
        d.setItem(COSName.getPDFName("T"), COSString(spec.text))
        d.setInt("Fam", spec.family.ordinal)
        d.setInt("B", if (spec.bold) 1 else 0)
        d.setInt("I", if (spec.italic) 1 else 0)
        d.setFloat("S", spec.sizePt)
        d.setLong("C", spec.argb.toLong() and 0xFFFFFFFFL)
        d.setInt("A", spec.align)
        d.setFloat("W", spec.widthPt)
        d.setFloat("X", spec.x)
        d.setFloat("Y", spec.topY)
        d.setInt("R", spec.rotationDeg)
        d.setFloat("LH", spec.lineHeight)
        if (spec.fontKey.isNotEmpty()) d.setString("FK", spec.fontKey)
        if (spec.translucent) d.setInt("TR", 1)
        return d
    }

    // The layout stored with a baked text box, or null for any other group.
    fun readSpec(tokens: List<Any>, group: DrawNode): TextBoxSpec? {
        val end = minOf(group.endIndex, tokens.lastIndex)
        var i = group.startIndex
        while (i < end) {
            val t = tokens[i]
            if (t is COSName && t.name == TAG) {
                val dict = tokens.getOrNull(i + 1) as? COSDictionary
                val bdc = tokens.getOrNull(i + 2)
                if (dict != null && bdc is Operator && bdc.name == "BDC") return specOf(dict)
            }
            i++
        }
        return null
    }

    private fun specOf(d: COSDictionary): TextBoxSpec? {
        val id = d.getString("ID") ?: return null
        val text = (d.getDictionaryObject(COSName.getPDFName("T")) as? COSString)?.string ?: return null
        return TextBoxSpec(
            id = id,
            text = text,
            family = TextFamily.values().getOrElse(d.getInt("Fam", 0)) { TextFamily.SANS },
            bold = d.getInt("B", 0) == 1,
            italic = d.getInt("I", 0) == 1,
            sizePt = d.getFloat("S", 14f),
            argb = d.getLong("C", 0xFF000000L).toInt(),
            align = d.getInt("A", 0),
            widthPt = d.getFloat("W", 0f),
            x = d.getFloat("X", 0f),
            topY = d.getFloat("Y", 0f),
            rotationDeg = d.getInt("R", 0),
            lineHeight = d.getFloat("LH", DEFAULT_LINE_HEIGHT),
            fontKey = d.getString("FK") ?: "",
            translucent = d.getInt("TR", 0) == 1,
        )
    }

    // Text-box groups on the page: leaf id -> box id.
    fun boxLeafIds(page: ParsedPage): Map<Int, String> {
        val out = HashMap<Int, String>()
        fun walk(node: DrawNode) {
            if (node.kind != NodeKind.GROUP) return
            if (InkBaker.isInkGroup(page.tokens, node) && node.children[0].kind == NodeKind.TEXT) {
                readSpec(page.tokens, node)?.let { out[node.children[0].id] = it.id }
            }
            for (child in node.children) walk(child)
        }
        walk(page.root)
        return out
    }

    // The ink group holding the text box with this id, in a freshly parsed page.
    fun findGroup(page: ParsedPage, boxId: String): DrawNode? {
        var found: DrawNode? = null
        fun walk(node: DrawNode) {
            if (found != null || node.kind != NodeKind.GROUP) return
            if (InkBaker.isInkGroup(page.tokens, node) && readSpec(page.tokens, node)?.id == boxId) {
                found = node
                return
            }
            for (child in node.children) walk(child)
        }
        walk(page.root)
        return found
    }

    // Tokens with the group removed, ready for append().
    fun without(tokens: List<Any>, group: DrawNode): List<Any> {
        val out = ArrayList<Any>(tokens.size)
        for (i in tokens.indices) if (i < group.startIndex || i > group.endIndex) out.add(tokens[i])
        return out
    }
}