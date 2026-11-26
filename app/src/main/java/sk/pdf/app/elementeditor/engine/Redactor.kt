// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import android.graphics.Bitmap
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

// What a redaction of one page actually did, for the summary shown to the user.
class RedactResult(
    // The page held images or other non-text artwork under a mark, so the whole page was
    // re-drawn as a picture (the only way to be sure nothing is left underneath).
    val flattened: Boolean,
    val glyphsRemoved: Int,
    val pathsRemoved: Int,
    val annotationsRemoved: Int,
)

/**
 * Real redaction: what is under a marked rectangle is removed from the file, and a black
 * box is drawn on top.
 *  - Text is cut out glyph by glyph; the following text keeps its position.
 *  - Vector shapes lying wholly inside a mark are deleted (partly covered ones stay
 *    underneath the black box).
 *  - A page with an image or form under a mark is rendered to a picture without the
 *    marked areas and replaces the page content, so no pixel of it survives.
 *  - Annotations (links, notes, form fields) touching a mark are removed.
 * The caller must save with a full rewrite so the discarded objects leave the file.
 */
object Redactor {

    private const val FLATTEN_DPI = 200
    private const val GLYPH_HIT = 0.3f // share of a glyph's box that must be covered
    private const val ASCENT = 0.8f
    private const val DESCENT = 0.25f

    fun redact(document: PDDocument, page: PDPage, rects: List<Bounds>): RedactResult {
        if (rects.isEmpty()) return RedactResult(false, 0, 0, 0)
        val parsed = ContentStreamEngine.parse(page)

        // Images and forms under a mark, or inline images anywhere (their position is not
        // tracked), cannot be cut out: the page is then redrawn as a picture.
        val hasInlineImage = parsed.tokens.any { it is Operator && (it.name == "BI" || it.name == "sh") }
        val needsFlatten = hasInlineImage || parsed.leaves.any { leaf ->
            leaf.kind == NodeKind.IMAGE && leaf.bounds?.let { b -> rects.any { overlaps(b, it) } } == true
        }
        val annotations = removeAnnotations(document, page, rects)
        runCatching { page.cosObject.removeItem(COSName.getPDFName("Thumb")) }

        if (needsFlatten) {
            flatten(document, page, rects)
            return RedactResult(true, 0, 0, annotations)
        }

        // Vector shapes that lie wholly under a mark.
        val dropRanges = ArrayList<Pair<Int, Int>>()
        for (leaf in parsed.leaves) {
            val b = leaf.bounds ?: continue
            if (leaf.kind == NodeKind.PATH && rects.any { inside(b, it) }) {
                dropRanges.add(leaf.startIndex to leaf.endIndex)
            }
        }
        val pathsRemoved = dropRanges.size

        val counter = IntArray(1)
        val replacements = redactText(parsed.tokens, page.resources, rects, counter)

        val drop = BooleanArray(parsed.tokens.size)
        for ((s, e) in dropRanges) for (i in s..e) if (i in drop.indices) drop[i] = true

        val rebuilt = ArrayList<Any>(parsed.tokens.size)
        var i = 0
        while (i < parsed.tokens.size) {
            val rep = replacements[i]
            when {
                rep != null -> {
                    rebuilt.addAll(rep.tokens)
                    i = rep.endIndex + 1
                }
                drop[i] -> i++
                else -> {
                    rebuilt.add(parsed.tokens[i])
                    i++
                }
            }
        }

        val out = InkBaker.openTokens(rebuilt, rects.size * 8)
        appendBlackBoxes(out, rects)
        ElementEditor.rewriteContent(document, page, out)
        return RedactResult(false, counter[0], pathsRemoved, annotations)
    }

    // ---- Text ------------------------------------------------------------------------

    private class Replacement(val endIndex: Int, val tokens: List<Any>)

    private class TextState {
        var ctm = Affine.IDENTITY
        var tm = Affine.IDENTITY
        var tlm = Affine.IDENTITY
        var font: PDFont? = null
        var size = 0f
        var tc = 0f
        var tw = 0f
        var th = 1f
        var leading = 0f
        fun copy() = TextState().also {
            it.ctm = ctm; it.tm = tm; it.tlm = tlm; it.font = font; it.size = size
            it.tc = tc; it.tw = tw; it.th = th; it.leading = leading
        }
    }

    // Walks the page's text operators and returns, keyed by the index of the first operand,
    // the tokens that replace each show operation that has glyphs under a mark.
    private fun redactText(
        tokens: List<Any>,
        resources: PDResources?,
        rects: List<Bounds>,
        removed: IntArray,
    ): Map<Int, Replacement> {
        val result = HashMap<Int, Replacement>()
        var st = TextState()
        val stack = ArrayList<TextState>()
        val fonts = HashMap<String, PDFont?>()
        val operands = ArrayList<COSBase>()
        var opStart = 0

        fun num(i: Int) = (operands.getOrNull(i) as? COSNumber)?.floatValue() ?: 0f
        fun move(tx: Float, ty: Float) {
            st.tlm = Affine.translate(tx, ty).then(st.tlm)
            st.tm = st.tlm
        }

        for (idx in tokens.indices) {
            val t = tokens[idx]
            if (t !is Operator) {
                if (t is COSBase) operands.add(t) else operands.clear()
                continue
            }
            when (t.name) {
                "q" -> stack.add(st.copy())
                "Q" -> if (stack.isNotEmpty()) {
                    val keepTm = st.tm; val keepTlm = st.tlm
                    st = stack.removeAt(stack.size - 1)
                    st.tm = keepTm; st.tlm = keepTlm
                }
                "cm" -> if (operands.size >= 6) {
                    st.ctm = Affine(num(0), num(1), num(2), num(3), num(4), num(5)).then(st.ctm)
                }
                "BT" -> { st.tm = Affine.IDENTITY; st.tlm = Affine.IDENTITY }
                "Tf" -> if (operands.size >= 2) {
                    val n = operands[0] as? COSName
                    st.size = num(1)
                    st.font = n?.let { fonts.getOrPut(it.name) { runCatching { resources?.getFont(it) }.getOrNull() } }
                }
                "Tc" -> st.tc = num(0)
                "Tw" -> st.tw = num(0)
                "Tz" -> st.th = num(0) / 100f
                "TL" -> st.leading = num(0)
                "Td" -> move(num(0), num(1))
                "TD" -> { st.leading = -num(1); move(num(0), num(1)) }
                "Tm" -> if (operands.size >= 6) {
                    st.tlm = Affine(num(0), num(1), num(2), num(3), num(4), num(5))
                    st.tm = st.tlm
                }
                "T*" -> move(0f, -st.leading)
                "Tj", "TJ", "'", "\"" -> {
                    if (t.name == "'" || t.name == "\"") {
                        if (t.name == "\"" && operands.size >= 3) { st.tw = num(0); st.tc = num(1) }
                        move(0f, -st.leading)
                    }
                    val shown = operands.lastOrNull()
                    val items: List<COSBase> = when (shown) {
                        is COSString -> listOf(shown)
                        is COSArray -> (0 until shown.size()).mapNotNull { shown.getObject(it) }
                        else -> emptyList()
                    }
                    val out = COSArray()
                    var hit = false
                    for (el in items) {
                        when (el) {
                            is COSString -> if (cutGlyphs(el, st, rects, out, removed)) hit = true
                            is COSNumber -> {
                                out.add(el)
                                st.tm = Affine.translate(-el.floatValue() / 1000f * st.size * st.th, 0f).then(st.tm)
                            }
                            else -> out.add(el)
                        }
                    }
                    if (hit) {
                        val rep = ArrayList<Any>()
                        // ' and " also move to the next line (and " sets spacing): keep that.
                        when (t.name) {
                            "'" -> rep.add(Operator.getOperator("T*"))
                            "\"" -> {
                                rep.add(COSFloat(num(0))); rep.add(Operator.getOperator("Tw"))
                                rep.add(COSFloat(num(1))); rep.add(Operator.getOperator("Tc"))
                                rep.add(Operator.getOperator("T*"))
                            }
                        }
                        rep.add(out)
                        rep.add(Operator.getOperator("TJ"))
                        result[opStart] = Replacement(idx, rep)
                    }
                }
            }
            operands.clear()
            opStart = idx + 1
        }
        return result
    }

    // Splits one shown string into the glyphs to keep and the ones under a mark, appending
    // the pieces to `out` (a hole becomes a TJ gap as wide as the removed glyph, so the
    // text after it does not move). Advances the text matrix like showing the string does.
    // Returns true when at least one glyph was cut.
    private fun cutGlyphs(
        s: COSString,
        st: TextState,
        rects: List<Bounds>,
        out: COSArray,
        removed: IntArray,
    ): Boolean {
        val font = st.font
        val bytes = s.bytes
        val size = st.size
        if (font == null || size == 0f) {
            // No way to measure the glyphs: leave the string, only keep the matrix roughly right.
            out.add(s)
            return false
        }
        val input = ByteArrayInputStream(bytes)
        val keep = ByteArrayOutputStream()
        var hit = false
        var gap = 0f // pending removed advance, in text-space units
        fun flushKeep() {
            if (keep.size() > 0) {
                out.add(COSString(keep.toByteArray()))
                keep.reset()
            }
        }
        fun flushGap() {
            if (gap != 0f) {
                out.add(COSFloat(-gap * 1000f / (size * st.th)))
                gap = 0f
            }
        }
        while (input.available() > 0) {
            val before = input.available()
            val code = try { font.readCode(input) } catch (_: Exception) { break }
            val len = before - input.available()
            val glyph = if (len > 0) bytes.copyOfRange(bytes.size - before, bytes.size - before + len) else ByteArray(0)
            val disp = try { font.getDisplacement(code).x } catch (_: Exception) { 0.5f }
            var adv = (disp * size + st.tc) * st.th
            if (code == 32 && len == 1) adv += st.tw * st.th
            val m = st.tm.then(st.ctm)
            val box = Bounds.empty()
            val w = disp * size * st.th
            for ((x, y) in listOf(0f to -DESCENT * size, w to -DESCENT * size, w to ASCENT * size, 0f to ASCENT * size)) {
                box.include(m.mapX(x, y), m.mapY(x, y))
            }
            val covered = rects.any { share(box, it) >= GLYPH_HIT }
            if (covered) {
                hit = true
                flushKeep()
                gap += adv
                removed[0]++
            } else {
                flushGap()
                keep.write(glyph)
            }
            st.tm = Affine.translate(adv, 0f).then(st.tm)
        }
        // bytes the font could not read are kept as they were
        val rest = input.readBytes()
        if (rest.isNotEmpty()) { flushGap(); keep.write(rest) }
        flushKeep()
        flushGap()
        return hit
    }

    // ---- Geometry helpers --------------------------------------------------------------

    private fun overlaps(a: Bounds, b: Bounds) =
        a.minX < b.maxX && a.maxX > b.minX && a.minY < b.maxY && a.maxY > b.minY

    private fun inside(inner: Bounds, outer: Bounds, tol: Float = 0.5f) =
        inner.minX >= outer.minX - tol && inner.maxX <= outer.maxX + tol &&
            inner.minY >= outer.minY - tol && inner.maxY <= outer.maxY + tol

    // Fraction of `a`'s area that lies inside `b`.
    private fun share(a: Bounds, b: Bounds): Float {
        val w = min(a.maxX, b.maxX) - max(a.minX, b.minX)
        val h = min(a.maxY, b.maxY) - max(a.minY, b.minY)
        if (w <= 0f || h <= 0f) return 0f
        val area = a.width * a.height
        return if (area <= 1e-6f) 1f else (w * h) / area
    }

    // ---- Black boxes, annotations, flattening -------------------------------------------

    private fun appendBlackBoxes(out: MutableList<Any>, rects: List<Bounds>) {
        out.add(InkBaker.op("q"))
        out.add(COSFloat(0f)); out.add(COSFloat(0f)); out.add(COSFloat(0f)); out.add(InkBaker.op("rg"))
        for (r in rects) {
            out.add(COSFloat(r.minX)); out.add(COSFloat(r.minY))
            out.add(COSFloat(r.width)); out.add(COSFloat(r.height))
            out.add(InkBaker.op("re"))
            out.add(InkBaker.op("f"))
        }
        out.add(InkBaker.op("Q"))
    }

    private fun removeAnnotations(document: PDDocument, page: PDPage, rects: List<Bounds>): Int {
        val annots = try { page.annotations } catch (_: Exception) { return 0 }
        val keep = ArrayList(annots)
        var gone = 0
        val acro = document.documentCatalog?.acroForm
        for (a in annots) {
            val r = a.rectangle ?: continue
            val b = Bounds(r.lowerLeftX, r.lowerLeftY, r.upperRightX, r.upperRightY)
            if (rects.none { overlaps(b, it) }) continue
            keep.remove(a)
            gone++
            // a form field's value would otherwise stay in the file
            runCatching {
                val name = a.cosObject.getString(COSName.T)
                val field = if (name != null) acro?.getField(name) else null
                if (field is PDTextField) field.setValue("")
            }
        }
        if (gone > 0) page.annotations = keep
        return gone
    }

    // Draws the page (without the marked areas) to a picture and makes that the page.
    private fun flatten(document: PDDocument, page: PDPage, rects: List<Bounds>) {
        val index = document.pages.indexOf(page)
        val scale = FLATTEN_DPI / 72f
        val bmp = PDFRenderer(document).renderImageWithDPI(index, FLATTEN_DPI.toFloat())
        val canvas = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLACK }

        val crop = page.cropBox
        val rot = ((page.rotation % 360) + 360) % 360
        val t = sk.pdf.app.elementeditor.ui.PageTransform(
            crop.lowerLeftX, crop.lowerLeftY, crop.width, crop.height, rot, scale,
        )
        for (r in rects) {
            val px = t.toRect(r)
            canvas.drawRect(px.left, px.top, px.right, px.bottom, paint)
        }

        // Everything old is dropped, resources included, so the file really loses it.
        page.resources = PDResources()
        page.cosObject.removeItem(COSName.getPDFName("Group"))
        val image = JPEGFactory.createFromImage(document, bmp, 0.8f)
        val sideways = rot == 90 || rot == 270
        val w = if (sideways) crop.height else crop.width
        val h = if (sideways) crop.width else crop.height
        val cx = (crop.lowerLeftX + crop.upperRightX) / 2f
        val cy = (crop.lowerLeftY + crop.upperRightY) / 2f
        val a = Math.toRadians(rot.toDouble())
        val c = Math.cos(a).toFloat()
        val s = Math.sin(a).toFloat()
        val x0 = cx - (w / 2f) * c + (h / 2f) * s
        val y0 = cy - (w / 2f) * s - (h / 2f) * c
        val baked = InkBaker.appendImage(page, emptyList(), image, x0, y0, w, h, rot)
        ElementEditor.rewriteContent(document, page, baked.tokens)
        bmp.recycle()
    }
}
