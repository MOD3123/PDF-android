// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Page formats offered by the "Create blank PDF" tool.
 * [label] is a locale-neutral paper name, so it needs no translation.
 */
enum class BlankPageFormat(val label: String, val rectangle: PDRectangle) {
    A3("A3", PDRectangle.A3),
    A4("A4", PDRectangle.A4),
    A5("A5", PDRectangle.A5),
    A6("A6", PDRectangle.A6),
    LETTER("Letter", PDRectangle.LETTER),
    LEGAL("Legal", PDRectangle.LEGAL),
    TABLOID("Tabloid", PDRectangle(792f, 1224f))
}

/**
 * Creates PDF documents consisting of empty pages.
 */
object BlankPdfCreator {

    const val MIN_PAGES = 1
    const val MAX_PAGES = 500

    /**
     * Writes a PDF with [pageCount] empty pages to [output].
     *
     * @return the number of pages written.
     */
    suspend fun create(
        context: Context,
        output: File,
        format: BlankPageFormat,
        landscape: Boolean,
        pageCount: Int
    ): Result<Int> = withContext(Dispatchers.IO) {
        val pages = pageCount.coerceIn(MIN_PAGES, MAX_PAGES)
        var document: PDDocument? = null
        try {
            PDFBoxResourceLoader.init(context.applicationContext)
            document = PDDocument()

            val base = format.rectangle
            val pageRect = if (landscape) {
                PDRectangle(base.height, base.width)
            } else {
                PDRectangle(base.width, base.height)
            }

            repeat(pages) { document.addPage(PDPage(pageRect)) }

            FileOutputStream(output).use { stream ->
                document.save(stream)
                stream.flush()
            }
            Result.success(pages)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            output.delete()
            Result.failure(e)
        } finally {
            try { document?.close() } catch (_: Exception) { }
        }
    }
}
