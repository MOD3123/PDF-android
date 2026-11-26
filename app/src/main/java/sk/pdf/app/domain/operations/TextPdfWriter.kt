// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Paginates plain text onto A4 pages with Android's text engine.
 * Unlike PDFBox's built-in Type1 fonts this supports full Unicode (e.g. Slovak diacritics).
 */
object TextPdfWriter {

    const val MAX_CHARS = 3_000_000

    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 40

    suspend fun write(text: String, out: File, monospace: Boolean = true): Result<Int> =
        withContext(Dispatchers.Default) {
            if (text.length > MAX_CHARS) {
                return@withContext Result.failure(IllegalArgumentException("Text too large"))
            }
            val doc = PdfDocument()
            try {
                val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFF111111.toInt()
                    textSize = 10f
                    typeface = if (monospace) Typeface.MONOSPACE else Typeface.SANS_SERIF
                }
                val contentW = PAGE_W - 2 * MARGIN
                val contentH = PAGE_H - 2 * MARGIN
                val source = text.replace("\t", "    ").ifEmpty { " " }

                val layout = StaticLayout.Builder
                    .obtain(source, 0, source.length, paint, contentW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .build()

                var line = 0
                var pageNo = 0
                while (line < layout.lineCount) {
                    val pageTop = layout.getLineTop(line)
                    var end = line
                    while (end < layout.lineCount && layout.getLineBottom(end) - pageTop <= contentH) end++
                    if (end == line) end = line + 1 // a single line taller than the page

                    pageNo++
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
                    val canvas = page.canvas
                    canvas.save()
                    canvas.translate(MARGIN.toFloat(), MARGIN.toFloat())
                    canvas.clipRect(0, 0, contentW, contentH)
                    canvas.translate(0f, -pageTop.toFloat())
                    layout.draw(canvas)
                    canvas.restore()
                    doc.finishPage(page)
                    line = end
                }

                FileOutputStream(out).use { doc.writeTo(it) }
                Result.success(pageNo)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                out.delete()
                Result.failure(e)
            } finally {
                doc.close()
            }
        }
}
