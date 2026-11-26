// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.poi.util.Units
import org.apache.poi.xwpf.usermodel.ParagraphAlignment
import org.apache.poi.xwpf.usermodel.TableWidthType
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STPageOrientation
import sk.pdf.app.R
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PdfToWordMode {
    /** Real text, tables, columns and pictures; pages without a text layer become images. */
    EDITABLE,
    /** Every page as an image: looks identical, nothing is editable. */
    PAGE_IMAGES
}

data class PdfToWordSummary(val pageCount: Int, val imagePageCount: Int)

/**
 * Converts a PDF into a .docx.
 *
 * In [PdfToWordMode.EDITABLE] the page content is reconstructed from the PDF content streams:
 *  - text with its real font family, size, bold / italic and colour,
 *  - paragraphs, headings, indentation, alignment, paragraph and line spacing,
 *  - tables (detected from the column structure of the text),
 *  - multi-column pages (reading order is column by column),
 *  - embedded pictures at their size, placed in reading order,
 *  - page size and page margins.
 *
 * What a PDF cannot tell us stays approximate: text wrapped around pictures, drawn shapes and
 * borders, and font files (Word substitutes a font that is not installed on the viewing device).
 * Use [PdfToWordMode.PAGE_IMAGES] when the exact look matters more than editability.
 */
class PdfToWordConverter {

    companion object {
        const val MAX_IMAGE_PAGES = 150
        private const val IMAGE_DPI = 150f
        private const val MAX_IMAGE_WIDTH_PX = 1654
        private const val MAX_EMBEDDED_IMAGE_SIDE = 1600
        private const val IMAGE_MODE_MARGIN_PT = 18f

        /** Appends [text] to the last run when the style matches, otherwise starts a new run. */
        private fun addText(dst: MutableList<Run>, text: String, style: Style) {
            val last = dst.lastOrNull()
            if (last != null && last.style == style) {
                dst[dst.lastIndex] = Run(last.text + text, style)
            } else {
                dst.add(Run(text, style))
            }
        }
    }

    // ---- model -------------------------------------------------------------

    private data class Style(val font: String, val size: Float, val bold: Boolean, val italic: Boolean, val color: Int)
    private class Run(val text: String, val style: Style)
    private class Word(val x: Float, val xEnd: Float, val y: Float, val size: Float, val runs: List<Run>) {
        val length: Int get() = runs.sumOf { it.text.length }
    }
    private class Seg(val x: Float, val xEnd: Float, val runs: List<Run>) {
        val len: Int = runs.sumOf { it.text.length }
    }
    private class Row(val y: Float, val size: Float, val segs: List<Seg>)
    private class Line(val y: Float, val x: Float, val xEnd: Float, val size: Float, val bold: Boolean, val runs: List<Run>)
    private class Img(val x: Float, val top: Float, val w: Float, val h: Float, val bytes: ByteArray, val png: Boolean)

    private sealed class Block {
        abstract val top: Float
        abstract val bottom: Float
    }
    private class ParaBlock(
        override val top: Float, override val bottom: Float,
        val runs: List<Run>, val indentPt: Float, val firstLinePt: Float,
        val align: Int, val lineMult: Double
    ) : Block()
    private class TableBlock(
        override val top: Float, override val bottom: Float,
        val colWidthsPt: List<Float>, val cells: List<List<List<Run>>>
    ) : Block()
    private class ImgBlock(override val top: Float, override val bottom: Float, val img: Img, val align: Int) : Block()

    private class Margins(val left: Float, val right: Float, val top: Float, val bottom: Float)

    // ---- PDF content readers ----------------------------------------------

    /** One [Word] per writeString call (PDFBox emits words), with font and colour per run. */
    private class TextCollector : PDFTextStripper() {
        val words = ArrayList<Word>()
        private val colors = HashMap<TextPosition, Int>()

        init { sortByPosition = true }

        override fun processTextPosition(text: TextPosition) {
            val rgb = try { graphicsState.nonStrokingColor.toRGB() and 0xFFFFFF } catch (_: Throwable) { 0 }
            colors[text] = rgb
            super.processTextPosition(text)
        }

        override fun writeString(text: String, textPositions: List<TextPosition>) {
            if (textPositions.isEmpty() || text.isBlank()) return
            val runs = ArrayList<Run>()
            var size = 0f
            for (tp in textPositions) {
                val unicode = tp.unicode
                if (unicode.isNullOrEmpty()) continue
                val style = styleOf(tp)
                size = max(size, style.size)
                addText(runs, unicode, style)
            }
            if (runs.isEmpty()) return
            val first = textPositions.first()
            val last = textPositions.last()
            words.add(Word(first.xDirAdj, last.xDirAdj + last.widthDirAdj, first.yDirAdj, size, runs))
        }

        private fun styleOf(tp: TextPosition): Style {
            val rawName = tp.font?.name ?: ""
            val lower = rawName.lowercase()
            val desc = try { tp.font?.fontDescriptor } catch (_: Throwable) { null }
            val bold = "bold" in lower || "black" in lower || "heavy" in lower || "semibold" in lower ||
                (desc?.fontWeight ?: 0f) >= 700f || desc?.isForceBold == true
            val italic = "italic" in lower || "oblique" in lower || desc?.isItalic == true
            val size = ((tp.fontSizeInPt * 2).roundToInt() / 2f).let { if (it > 0f) it else 11f }
            return Style(FontNames.map(rawName), size, bold, italic, colors[tp] ?: 0)
        }
    }

    private class RawImage(val x: Float, val y: Float, val w: Float, val h: Float, val xobj: PDImageXObject)

    /** Records the position of every raster image drawn on a page (including inside forms). */
    private class ImageCollector : PDFStreamEngine() {
        val found = ArrayList<RawImage>()

        init {
            addOperator(Concatenate())
            addOperator(Save())
            addOperator(Restore())
            addOperator(SetMatrix())
        }

        override fun processOperator(operator: Operator, operands: List<COSBase>) {
            if (operator.name == "Do") {
                val name = operands.firstOrNull() as? COSName ?: return
                val xobject = resources.getXObject(name)
                if (xobject is PDImageXObject) {
                    val m = graphicsState.currentTransformationMatrix
                    found.add(RawImage(m.translateX, m.translateY, m.scalingFactorX, m.scalingFactorY, xobject))
                } else if (xobject is PDFormXObject) {
                    showForm(xobject)
                }
            } else {
                super.processOperator(operator, operands)
            }
        }
    }

    /** PDF font names ("ABCDEF+TimesNewRomanPS-BoldMT") -> Word font families. */
    private object FontNames {
        private val known = listOf(
            "timesnewroman" to "Times New Roman", "times" to "Times New Roman",
            "arial" to "Arial", "helvetica" to "Arial",
            "couriernew" to "Courier New", "courier" to "Courier New",
            "calibri" to "Calibri", "cambria" to "Cambria", "verdana" to "Verdana",
            "tahoma" to "Tahoma", "georgia" to "Georgia", "trebuchet" to "Trebuchet MS",
            "garamond" to "Garamond", "palatino" to "Palatino Linotype", "bookantiqua" to "Book Antiqua",
            "consolas" to "Consolas", "segoeui" to "Segoe UI", "comicsans" to "Comic Sans MS",
            "lucida" to "Lucida Sans", "century" to "Century Gothic", "candara" to "Candara"
        )
        private val cache = HashMap<String, String>()

        fun map(raw: String): String = cache.getOrPut(raw) { compute(raw) }

        private fun compute(raw: String): String {
            val base = raw.substringAfter('+', raw).substringBefore('-').substringBefore(',')
            val key = base.lowercase().replace(" ", "")
            known.firstOrNull { key.contains(it.first) }?.let { return it.second }
            val clean = base.replace(Regex("(PSMT|MT|PS)$"), "")
                .replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").trim()
            return if (clean.length >= 3 && clean.none { it.isDigit() } && clean.any { it.isLetter() }) clean else "Arial"
        }
    }

    // ---- conversion --------------------------------------------------------

    suspend fun convert(
        context: Context,
        source: File,
        out: File,
        mode: PdfToWordMode,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<PdfToWordSummary> = withContext(Dispatchers.IO) {
        var pdf: PDDocument? = null
        var docx: XWPFDocument? = null
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            val pdfDoc: PDDocument = try {
                PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly())
            } catch (e: InvalidPasswordException) {
                return@withContext Result.failure(IllegalStateException(context.getString(R.string.pdf_to_word_encrypted)))
            }
            pdf = pdfDoc

            val total = pdfDoc.numberOfPages
            if (total == 0) return@withContext Result.failure(IllegalStateException(context.getString(R.string.pdf_to_word_empty)))
            val editable = mode == PdfToWordMode.EDITABLE
            if (!editable && total > MAX_IMAGE_PAGES) {
                return@withContext Result.failure(
                    IllegalStateException(context.getString(R.string.pdf_to_word_too_many_pages, MAX_IMAGE_PAGES))
                )
            }

            // ---- 1. read the text layer of every page ----------------------
            val pageWords: List<List<Word>> = if (editable) {
                (1..total).map { p ->
                    coroutineContext.ensureActive()
                    val collector = TextCollector().apply { startPage = p; endPage = p }
                    collector.getText(pdfDoc)
                    onProgress(p, total * 2)
                    collector.words
                }
            } else List(total) { emptyList() }

            val fallbackPages = pageWords.count { it.isEmpty() }
            if (fallbackPages > MAX_IMAGE_PAGES) {
                return@withContext Result.failure(
                    IllegalStateException(context.getString(R.string.pdf_to_word_too_many_pages, MAX_IMAGE_PAGES))
                )
            }

            val bodySize = dominantSize(pageWords.flatten())
            val (pageW, pageH) = pageSize(pdfDoc.getPage(0))
            val margins = if (editable) detectMargins(pageWords.flatten(), pageW, pageH)
            else Margins(IMAGE_MODE_MARGIN_PT, IMAGE_MODE_MARGIN_PT, IMAGE_MODE_MARGIN_PT, IMAGE_MODE_MARGIN_PT)

            // ---- 2. build the document -------------------------------------
            val doc = XWPFDocument()
            docx = doc
            setPageLayout(doc, pageW, pageH, margins)
            val contentW = pageW - margins.left - margins.right
            val contentH = pageH - margins.top - margins.bottom

            var imagePages = 0
            for (p in 0 until total) {
                coroutineContext.ensureActive()
                val words = pageWords[p]
                val pageBreak = p > 0

                if (words.isEmpty()) {
                    if (renderer == null) {
                        val descriptor = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
                        pfd = descriptor
                        renderer = PdfRenderer(descriptor)
                    }
                    val paragraph = doc.createParagraph()
                    if (pageBreak) paragraph.isPageBreak = true
                    addPageImage(paragraph, renderer, p, contentW, contentH)
                    imagePages++
                } else {
                    val page = pdfDoc.getPage(p)
                    val (w, h) = pageSize(page)
                    val images = extractImages(page, w, h)
                    val blocks = layoutPage(words, images, bodySize)
                    writeBlocks(doc, blocks, pageBreak, margins.top, contentW, contentH)
                }
                onProgress(if (editable) total + p + 1 else p + 1, if (editable) total * 2 else total)
            }

            FileOutputStream(out).use { doc.write(it) }
            Result.success(PdfToWordSummary(total, imagePages))
        } catch (e: kotlinx.coroutines.CancellationException) {
            out.delete()
            throw e
        } catch (e: Throwable) {
            out.delete()
            Result.failure(if (e is Exception) e else RuntimeException(e))
        } finally {
            try { renderer?.close() } catch (_: Exception) { }
            try { pfd?.close() } catch (_: Exception) { }
            try { docx?.close() } catch (_: Exception) { }
            try { pdf?.close() } catch (_: Exception) { }
        }
    }

    // ---- page geometry -------------------------------------------------------

    private fun pageSize(page: PDPage): Pair<Float, Float> {
        val box = page.cropBox
        val rotated = page.rotation % 180 != 0
        return if (rotated) box.height to box.width else box.width to box.height
    }

    private fun dominantSize(words: List<Word>): Float {
        if (words.isEmpty()) return 11f
        val weights = HashMap<Int, Int>()
        for (w in words) weights.merge((w.size * 2).roundToInt(), w.length, Int::plus)
        return weights.maxByOrNull { it.value }!!.key / 2f
    }

    private fun detectMargins(words: List<Word>, pageW: Float, pageH: Float): Margins {
        if (words.isEmpty()) return Margins(54f, 54f, 54f, 54f)
        fun clamp(v: Float) = v.coerceIn(18f, 144f)
        return Margins(
            left = clamp(words.minOf { it.x }),
            right = clamp(pageW - words.maxOf { it.xEnd }),
            top = clamp(words.minOf { it.y - it.size }),
            bottom = clamp(pageH - words.maxOf { it.y })
        )
    }

    private fun setPageLayout(docx: XWPFDocument, widthPt: Float, heightPt: Float, m: Margins) {
        val body = docx.document.body
        val sect = if (body.isSetSectPr) body.sectPr else body.addNewSectPr()
        val size = if (sect.isSetPgSz) sect.pgSz else sect.addNewPgSz()
        size.setW(BigInteger.valueOf((widthPt * 20).roundToInt().toLong()))
        size.setH(BigInteger.valueOf((heightPt * 20).roundToInt().toLong()))
        if (widthPt > heightPt) size.setOrient(STPageOrientation.LANDSCAPE)
        val mar = if (sect.isSetPgMar) sect.pgMar else sect.addNewPgMar()
        fun tw(pt: Float) = BigInteger.valueOf((pt * 20).roundToInt().toLong())
        mar.setLeft(tw(m.left)); mar.setRight(tw(m.right)); mar.setTop(tw(m.top)); mar.setBottom(tw(m.bottom))
    }

    // ---- embedded images -------------------------------------------------------

    private fun extractImages(page: PDPage, pageW: Float, pageH: Float): List<Img> {
        if (page.rotation != 0) return emptyList() // coordinates would need rotating
        val collector = ImageCollector()
        try {
            collector.processPage(page)
        } catch (_: Throwable) {
            return emptyList()
        }
        val box = page.cropBox
        val result = ArrayList<Img>()
        for (raw in collector.found) {
            val w = abs(raw.w)
            val h = abs(raw.h)
            if (w < 6f || h < 6f) continue
            // A page-sized picture behind recognised text is a scan: do not duplicate it.
            if (w * h > 0.8f * pageW * pageH) continue
            val bitmap = try { raw.xobj.image } catch (_: Throwable) { null } ?: continue
            try {
                val scale = min(1f, MAX_EMBEDDED_IMAGE_SIDE.toFloat() / max(bitmap.width, bitmap.height))
                val scaled = if (scale < 1f) {
                    Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                        (bitmap.height * scale).roundToInt().coerceAtLeast(1), true)
                } else bitmap
                val png = scaled.hasAlpha()
                val bytes = ByteArrayOutputStream().use { bos ->
                    scaled.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, bos)
                    bos.toByteArray()
                }
                if (scaled !== bitmap) scaled.recycle()
                result.add(
                    Img(
                        x = raw.x - box.lowerLeftX,
                        top = box.upperRightY - (raw.y + h),
                        w = w, h = h, bytes = bytes, png = png
                    )
                )
            } catch (_: Throwable) {
                // skip images we cannot decode / encode
            } finally {
                bitmap.recycle()
            }
        }
        return result
    }

    // ---- layout analysis -----------------------------------------------------------

    private fun layoutPage(words: List<Word>, images: List<Img>, bodySize: Float): List<Block> {
        val rows = wordsToRows(words)
        val minX = rows.minOf { it.segs.first().x }
        val maxX = rows.maxOf { it.segs.last().xEnd }
        val gutter = findGutter(rows, minX, maxX) ?: return buildFlow(rows, images, bodySize)

        // Two-column page: full-width rows form their own bands, rows split by the gutter are
        // emitted left column first, then right column.
        val out = ArrayList<Block>()
        var idx = 0
        while (idx < rows.size) {
            val crossing = rowCrosses(rows[idx], gutter)
            var j = idx + 1
            while (j < rows.size && rowCrosses(rows[j], gutter) == crossing) j++
            val band = rows.subList(idx, j)
            val bandTop = if (idx == 0) -Float.MAX_VALUE else band.first().y - band.first().size
            val bandBottom = if (j < rows.size) rows[j].y - rows[j].size else Float.MAX_VALUE
            val bandImages = images.filter { it.top >= bandTop && it.top < bandBottom }
            if (crossing) {
                out.addAll(buildFlow(band, bandImages, bodySize))
            } else {
                val left = band.mapNotNull { r ->
                    r.segs.filter { it.x < gutter }.takeIf { it.isNotEmpty() }?.let { Row(r.y, r.size, it) }
                }
                val right = band.mapNotNull { r ->
                    r.segs.filter { it.x >= gutter }.takeIf { it.isNotEmpty() }?.let { Row(r.y, r.size, it) }
                }
                out.addAll(buildFlow(left, bandImages.filter { it.x + it.w / 2 < gutter }, bodySize))
                out.addAll(buildFlow(right, bandImages.filter { it.x + it.w / 2 >= gutter }, bodySize))
            }
            idx = j
        }
        return out
    }

    private fun rowCrosses(row: Row, gutter: Float): Boolean =
        row.segs.any { it.x < gutter + 4f && it.xEnd > gutter - 4f }

    /**
     * Finds the vertical gutter of a two-column prose page. Returns null for single-column
     * pages and for table-like layouts (short cells instead of long text lines).
     */
    private fun findGutter(rows: List<Row>, minX: Float, maxX: Float): Float? {
        if (rows.size < 8 || maxX - minX < 200f) return null
        val width = maxX - minX
        var best: Float? = null
        var bestBoth = 0
        var bestAvg = 0f
        var gx = minX + 0.3f * width
        while (gx <= minX + 0.7f * width) {
            var crossing = 0
            var both = 0
            var leftLen = 0
            var rightLen = 0
            for (r in rows) {
                var left = false
                var right = false
                var cross = false
                var l = 0
                var rr = 0
                for (s in r.segs) {
                    when {
                        s.x < gx + 4f && s.xEnd > gx - 4f -> cross = true
                        s.xEnd <= gx - 4f -> { left = true; l += s.len }
                        else -> { right = true; rr += s.len }
                    }
                }
                if (cross) crossing++ else if (left && right) { both++; leftLen += l; rightLen += rr }
            }
            if (crossing <= 0.1f * rows.size && both >= max(5f, 0.4f * rows.size) && both > bestBoth) {
                best = gx
                bestBoth = both
                bestAvg = min(leftLen, rightLen).toFloat() / both
            }
            gx += 2f
        }
        return if (best != null && bestAvg >= 28f) best else null
    }

    private fun wordsToRows(words: List<Word>): List<Row> {
        val sorted = words.sortedBy { it.y }
        val groups = ArrayList<MutableList<Word>>()
        var rowY = 0f
        for (w in sorted) {
            val cur = groups.lastOrNull()
            if (cur != null && abs(w.y - rowY) < 0.5f * max(w.size, cur.first().size)) {
                cur.add(w)
            } else {
                groups.add(mutableListOf(w))
                rowY = w.y
            }
        }
        return groups.map { group ->
            val ws = group.sortedBy { it.x }
            val size = ws.maxOf { it.size }
            val segs = ArrayList<Seg>()
            var runs = ArrayList(ws[0].runs)
            var segX = ws[0].x
            var segEnd = ws[0].xEnd
            for (idx in 1 until ws.size) {
                val w = ws[idx]
                if (w.x - segEnd > 0.9f * size) {
                    segs.add(Seg(segX, segEnd, runs))
                    runs = ArrayList(w.runs)
                    segX = w.x
                    segEnd = w.xEnd
                } else {
                    appendRuns(runs, w.runs, true)
                    segEnd = max(segEnd, w.xEnd)
                }
            }
            segs.add(Seg(segX, segEnd, runs))
            Row(ws[0].y, size, segs)
        }
    }

    private fun buildFlow(rows: List<Row>, images: List<Img>, bodySize: Float): List<Block> {
        if (rows.isEmpty() && images.isEmpty()) return emptyList()
        val blocks = ArrayList<Block>()
        val minX = rows.minOfOrNull { it.segs.first().x } ?: 0f
        val maxX = rows.maxOfOrNull { it.segs.last().xEnd } ?: 0f

        val pending = ArrayList<Row>()
        fun flush() {
            if (pending.isNotEmpty()) {
                blocks.addAll(paragraphsFrom(pending.map { rowToLine(it) }, bodySize, minX, maxX))
                pending.clear()
            }
        }

        var i = 0
        while (i < rows.size) {
            val table = tryTable(rows, i)
            if (table != null) {
                flush()
                blocks.add(table.first)
                i = table.second
                continue
            }
            // A picture starting between two rows ends the current paragraph.
            val prevY = rows.getOrNull(i - 1)?.y
            if (prevY != null && images.any { it.top > prevY && it.top < rows[i].y - rows[i].size * 0.5f }) flush()
            pending.add(rows[i])
            i++
        }
        flush()

        val contentMid = (minX + maxX) / 2
        for (img in images) {
            val center = img.x + img.w / 2
            val align = when {
                maxX <= minX -> 0
                abs(center - contentMid) < 0.08f * (maxX - minX) && img.w < 0.9f * (maxX - minX) -> 1
                img.x + img.w >= maxX - 4f && img.x > minX + 0.3f * (maxX - minX) -> 2
                else -> 0
            }
            blocks.add(ImgBlock(img.top, img.top + img.h, img, align))
        }
        blocks.sortBy { it.top }
        return blocks
    }

    // ---- tables ------------------------------------------------------------------

    /**
     * Detects a table starting at [start] using column projection: vertical bands that no text
     * crosses in any row of the run separate the columns.
     */
    private fun tryTable(rows: List<Row>, start: Int): Pair<TableBlock, Int>? {
        if (rows[start].segs.size < 2) return null
        var j = start
        while (j < rows.size) {
            val r = rows[j]
            if (j > start && r.y - rows[j - 1].y > 3.5f * max(r.size, rows[j - 1].size)) break
            if (r.segs.size >= 2) {
                j++
            } else if (j + 1 < rows.size && rows[j + 1].segs.size >= 2 && r.segs[0].len < 40 &&
                rows[j + 1].y - r.y <= 3.5f * max(r.size, rows[j + 1].size)
            ) {
                j++ // a row with a single filled cell between two normal rows
            } else break
        }
        val count = j - start
        if (count < 2) return null
        val run = rows.subList(start, j)

        val ranges = run.flatMap { r -> r.segs.map { it.x to it.xEnd } }.sortedBy { it.first }
        val bands = ArrayList<FloatArray>()
        for ((a, b) in ranges) {
            val last = bands.lastOrNull()
            if (last != null && a - last[1] < 6f) last[1] = max(last[1], b) else bands.add(floatArrayOf(a, b))
        }
        if (bands.size < 2 || bands.size > 12) return null
        if (count < 3 && bands.size < 3) return null

        val allSegs = run.flatMap { it.segs }
        if (allSegs.sumOf { it.len }.toFloat() / allSegs.size > 60f) return null // prose, not cells

        val cells = run.map { r ->
            val cols = List(bands.size) { ArrayList<Run>() }
            for (s in r.segs) {
                val center = (s.x + s.xEnd) / 2
                val k = bands.indexOfFirst { center >= it[0] - 1f && center <= it[1] + 1f }.let { if (it < 0) 0 else it }
                appendRuns(cols[k], s.runs, cols[k].isNotEmpty())
            }
            cols.map { it as List<Run> }
        }
        val widths = bands.indices.map { k ->
            if (k < bands.lastIndex) bands[k + 1][0] - bands[k][0] else bands[k][1] - bands[k][0] + 6f
        }
        val size = run.first().size
        val block = TableBlock(run.first().y - 0.9f * size, run.last().y + 0.25f * run.last().size, widths, cells)
        return block to j
    }

    // ---- paragraphs ------------------------------------------------------------------

    private val bulletStart = Regex("^\\s*([•●○▪■◦‣\\-–*]|\\d{1,3}[.)])\\s")

    private fun rowToLine(r: Row): Line {
        val runs = ArrayList<Run>()
        r.segs.forEachIndexed { i, s ->
            if (i > 0 && runs.isNotEmpty()) addText(runs, "   ", runs.last().style)
            for (run in s.runs) addText(runs, run.text, run.style)
        }
        return Line(r.y, r.segs.first().x, r.segs.last().xEnd, r.size, runs.all { it.style.bold }, runs)
    }

    private fun paragraphsFrom(lines: List<Line>, bodySize: Float, minX: Float, maxX: Float): List<Block> {
        val result = ArrayList<Block>()
        var group = ArrayList<Line>()
        val width = maxX - minX

        fun flush() {
            if (group.isNotEmpty()) result.add(makeParagraph(group, minX, maxX))
            group = ArrayList()
        }

        for (line in lines) {
            val prev = group.lastOrNull()
            val startNew = prev == null ||
                (line.y - prev.y) > 1.7f * max(prev.size, line.size) ||
                abs(line.size - prev.size) > 0.15f * prev.size ||
                line.bold != prev.bold ||
                bulletStart.containsMatchIn(line.runs.first().text) ||
                (line.x - prev.x) > 1.5f * line.size ||
                (width > 0f && (maxX - prev.xEnd) > 0.3f * width)
            if (startNew) flush()
            group.add(line)
        }
        flush()
        return result
    }

    private fun makeParagraph(group: List<Line>, minX: Float, maxX: Float): ParaBlock {
        val runs = ArrayList<Run>()
        for ((i, line) in group.withIndex()) {
            if (i == 0) {
                runs.addAll(line.runs)
            } else {
                val lastText = runs.lastOrNull()?.text.orEmpty()
                val firstChar = line.runs.firstOrNull()?.text?.firstOrNull()
                if (lastText.endsWith("-") && firstChar != null && firstChar.isLowerCase()) {
                    // re-join a word hyphenated at the end of the line
                    val last = runs.removeAt(runs.lastIndex)
                    if (last.text.length > 1) runs.add(Run(last.text.dropLast(1), last.style))
                    appendRuns(runs, line.runs, false)
                } else {
                    appendRuns(runs, line.runs, true)
                }
            }
        }

        val first = group.first()
        val last = group.last()
        val size = first.size
        val center = (minX + maxX) / 2
        val align = when {
            group.all { abs((it.x + it.xEnd) / 2 - center) < 8f } &&
                first.x - minX > 12f && maxX - first.xEnd > 12f -> 1
            group.all { maxX - it.xEnd < 6f } && first.x - minX > 30f -> 2
            else -> 0
        }
        val leftMost = group.minOf { it.x }
        val indent = if (align == 0) max(0f, leftMost - minX) else 0f
        val firstLine = if (align == 0) max(0f, first.x - leftMost) else 0f
        val mult = if (group.size >= 2) {
            val pitch = (last.y - first.y) / (group.size - 1)
            (pitch / (size * 1.15f)).toDouble().coerceIn(0.8, 3.0)
        } else 1.0
        return ParaBlock(first.y - 0.9f * size, last.y + 0.25f * last.size, runs, indent, firstLine, align, mult)
    }

    // ---- writing -------------------------------------------------------------------------

    private fun writeBlocks(
        doc: XWPFDocument,
        blocks: List<Block>,
        pageBreak: Boolean,
        topMargin: Float,
        contentW: Float,
        contentH: Float
    ) {
        var pendingBreak = pageBreak
        var prevBottom = topMargin
        var lastWasTable = false

        if (blocks.isEmpty() && pendingBreak) tinyParagraph(doc, true)

        for (b in blocks) {
            val before = (b.top - prevBottom).coerceIn(0f, 400f)
            when (b) {
                is ParaBlock -> {
                    val p = doc.createParagraph()
                    if (pendingBreak) { p.isPageBreak = true; pendingBreak = false }
                    p.setSpacingBefore(twips(before))
                    p.setSpacingAfter(0)
                    p.setSpacingBetween(b.lineMult)
                    p.alignment = when (b.align) {
                        1 -> ParagraphAlignment.CENTER
                        2 -> ParagraphAlignment.RIGHT
                        else -> ParagraphAlignment.LEFT
                    }
                    if (b.indentPt > 4f) p.setIndentationLeft(twips(min(b.indentPt, contentW * 0.8f)))
                    if (b.firstLinePt > 4f) p.setFirstLineIndent(twips(min(b.firstLinePt, contentW * 0.5f)))
                    addRuns(p, b.runs)
                }
                is ImgBlock -> {
                    val p = doc.createParagraph()
                    if (pendingBreak) { p.isPageBreak = true; pendingBreak = false }
                    p.setSpacingBefore(twips(before))
                    p.setSpacingAfter(0)
                    p.alignment = when (b.align) {
                        1 -> ParagraphAlignment.CENTER
                        2 -> ParagraphAlignment.RIGHT
                        else -> ParagraphAlignment.LEFT
                    }
                    val scale = min(1f, min(contentW / b.img.w, contentH * 0.95f / b.img.h))
                    try {
                        p.createRun().addPicture(
                            ByteArrayInputStream(b.img.bytes),
                            if (b.img.png) XWPFDocument.PICTURE_TYPE_PNG else XWPFDocument.PICTURE_TYPE_JPEG,
                            if (b.img.png) "image.png" else "image.jpg",
                            Units.toEMU((b.img.w * scale).toDouble()),
                            Units.toEMU((b.img.h * scale).toDouble())
                        )
                    } catch (_: Exception) {
                        // an undecodable picture must not abort the whole conversion
                    }
                }
                is TableBlock -> {
                    // Two tables in a row would be merged by Word; a table cannot carry a page break.
                    if (lastWasTable || pendingBreak) {
                        tinyParagraph(doc, pendingBreak)
                        pendingBreak = false
                    }
                    writeTable(doc, b, contentW)
                }
            }
            lastWasTable = b is TableBlock
            prevBottom = b.bottom
        }
        if (lastWasTable) tinyParagraph(doc, false)
    }

    private fun writeTable(doc: XWPFDocument, b: TableBlock, contentW: Float) {
        val rows = b.cells.size
        val cols = b.colWidthsPt.size
        val table = doc.createTable(rows, cols)
        val totalPt = b.colWidthsPt.sum()
        val scale = if (totalPt > contentW) contentW / totalPt else 1f

        runCatching {
            table.setWidthType(TableWidthType.DXA)
            table.setWidth(twips(totalPt * scale))
        }
        runCatching {
            val line = XWPFTable.XWPFBorderType.SINGLE
            table.setInsideHBorder(line, 4, 0, "BFBFBF")
            table.setInsideVBorder(line, 4, 0, "BFBFBF")
            table.setTopBorder(line, 4, 0, "BFBFBF")
            table.setBottomBorder(line, 4, 0, "BFBFBF")
            table.setLeftBorder(line, 4, 0, "BFBFBF")
            table.setRightBorder(line, 4, 0, "BFBFBF")
        }

        val numeric = Regex("^[-+]?[\\d\\s.,%€$]+$")
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val cell = table.getRow(r).getCell(c)
                cell.setWidth(twips(b.colWidthsPt[c] * scale).toString())
                val runs = b.cells[r][c]
                val p = cell.paragraphs.first()
                p.setSpacingBefore(0)
                p.setSpacingAfter(0)
                if (runs.isNotEmpty()) {
                    addRuns(p, runs)
                    val text = runs.joinToString("") { it.text }.trim()
                    if (numeric.matches(text)) p.alignment = ParagraphAlignment.RIGHT
                }
            }
        }
    }

    private fun tinyParagraph(doc: XWPFDocument, pageBreak: Boolean) {
        val p = doc.createParagraph()
        if (pageBreak) p.isPageBreak = true
        p.setSpacingBefore(0)
        p.setSpacingAfter(0)
        p.setSpacingBetween(1.0)
        runCatching {
            val ctp = p.getCTP()
            val ppr = if (ctp.isSetPPr()) ctp.getPPr() else ctp.addNewPPr()
            val rpr = if (ppr.isSetRPr()) ppr.getRPr() else ppr.addNewRPr()
            rpr.addNewSz().setVal(BigInteger.valueOf(2)) // 1 pt paragraph mark
        }
    }

    private fun addRuns(p: XWPFParagraph, runs: List<Run>) {
        for (r in runs) {
            val text = xmlSafe(r.text)
            if (text.isEmpty()) continue
            val x = p.createRun()
            x.setText(text)
            x.setFontFamily(r.style.font)
            x.setFontSize(r.style.size.roundToInt().coerceIn(1, 400))
            if (r.style.bold) x.setBold(true)
            if (r.style.italic) x.setItalic(true)
            if (r.style.color != 0) x.setColor(String.format("%06X", r.style.color))
        }
    }

    private fun twips(pt: Float): Int = (pt * 20).roundToInt()

    /** Removes characters that are illegal in XML 1.0 (Word refuses to open such files). */
    private fun xmlSafe(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ok = cp == 9 || cp == 10 || cp == 13 || cp in 0x20..0xD7FF || cp in 0xE000..0xFFFD || cp in 0x10000..0x10FFFF
            if (ok) sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    // ---- run helpers ---------------------------------------------------------------------------

    private fun appendRuns(dst: MutableList<Run>, src: List<Run>, spaced: Boolean) {
        if (spaced && dst.isNotEmpty()) addText(dst, " ", dst.last().style)
        for (r in src) addText(dst, r.text, r.style)
    }

    // ---- page images (scans / "Page images" mode) --------------------------------------------

    private fun addPageImage(
        paragraph: XWPFParagraph,
        renderer: PdfRenderer?,
        pageIndex: Int,
        maxWidthPt: Float,
        maxHeightPt: Float
    ) {
        val r = renderer ?: return
        r.openPage(pageIndex).use { page ->
            val widthPx = min(MAX_IMAGE_WIDTH_PX, (page.width * IMAGE_DPI / 72f).roundToInt()).coerceAtLeast(1)
            val heightPx = (widthPx.toFloat() * page.height / page.width).roundToInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                val bytes = ByteArrayOutputStream().use { bos ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bos)
                    bos.toByteArray()
                }
                // Fit inside the content box with a little slack, otherwise Word adds blank pages.
                val scale = min(maxWidthPt / page.width, maxHeightPt / page.height) * 0.98f
                paragraph.setSpacingBefore(0)
                paragraph.setSpacingAfter(0)
                paragraph.createRun().addPicture(
                    ByteArrayInputStream(bytes),
                    XWPFDocument.PICTURE_TYPE_JPEG,
                    "page_${pageIndex + 1}.jpg",
                    Units.toEMU((page.width * scale).toDouble()),
                    Units.toEMU((page.height * scale).toDouble())
                )
            } finally {
                bitmap.recycle()
            }
        }
    }
}

