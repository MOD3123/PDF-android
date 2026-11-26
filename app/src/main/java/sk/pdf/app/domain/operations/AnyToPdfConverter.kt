// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import android.content.Context
import android.net.Uri
import sk.pdf.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/** Kinds of input the "Create PDF" tool understands. */
enum class PdfSourceKind(val extensions: Set<String>) {
    WORD(setOf("docx", "docm")),
    WORD_LEGACY(setOf("doc")),
    EXCEL(setOf("xlsx", "xlsm")),
    EXCEL_LEGACY(setOf("xls")),
    POWERPOINT(setOf("pptx")),
    POWERPOINT_LEGACY(setOf("ppt")),
    EML(setOf("eml")),
    MHTML(setOf("mhtml", "mht")),
    HTML(setOf("html", "htm", "xhtml")),
    IMAGE(setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif")),
    SVG(setOf("svg")),
    MARKDOWN(setOf("md", "markdown", "mdown")),
    XML(setOf("xml")),
    TEXT(setOf("txt", "text", "log", "csv", "tsv", "json", "yaml", "yml", "ini", "conf", "cfg", "properties"));

    /** Old binary Office formats we cannot render faithfully. */
    val isUnsupportedLegacy: Boolean
        get() = this == EXCEL_LEGACY || this == POWERPOINT_LEGACY

    companion object {
        /** Detects the kind from the file name first, then from the MIME type. */
        fun detect(fileName: String, mimeType: String? = null): PdfSourceKind? {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            entries.firstOrNull { ext in it.extensions }?.let { return it }

            val mime = mimeType?.lowercase(Locale.ROOT) ?: return null
            return when {
                mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> WORD
                mime == "application/msword" -> WORD_LEGACY
                mime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> EXCEL
                mime == "application/vnd.ms-excel" -> EXCEL_LEGACY
                mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> POWERPOINT
                mime == "application/vnd.ms-powerpoint" -> POWERPOINT_LEGACY
                mime == "message/rfc822" -> EML
                mime == "multipart/related" || mime == "application/x-mimearchive" -> MHTML
                mime == "text/html" || mime == "application/xhtml+xml" -> HTML
                mime == "image/svg+xml" -> SVG
                mime.startsWith("image/") -> IMAGE
                mime == "text/markdown" || mime == "text/x-markdown" -> MARKDOWN
                mime == "text/xml" || mime == "application/xml" -> XML
                mime.startsWith("text/") || mime == "application/json" -> TEXT
                else -> null
            }
        }
    }
}

/**
 * Converts every supported [PdfSourceKind] other than DOCX (handled by the existing
 * WebView/POI pipeline) into a PDF file.
 *
 * Rendering strategy:
 *  - Excel / PowerPoint / images -> existing converters
 *  - Plain text, XML, CSV, JSON, legacy .doc text -> [TextPdfWriter] (full Unicode, exact pagination)
 *  - HTML, MHTML, EML, Markdown, SVG -> rendered through the WebView based [HtmlToPdfConverter].
 *    Everything except a plain .html file is sandboxed (no scripts, no network access).
 */
class AnyToPdfConverter {

    private val office = OfficeConverter()
    private val htmlConverter = HtmlToPdfConverter()
    private val imageConverter = ImageConverter()

    private val maxInputBytes = 50L * 1024 * 1024

    suspend fun convert(context: Context, source: File, out: File, kind: PdfSourceKind): Result<Unit> {
        if (kind.isUnsupportedLegacy) {
            return Result.failure(UnsupportedOperationException(context.getString(R.string.create_pdf_legacy_unsupported)))
        }
        if (source.length() > maxInputBytes) {
            return Result.failure(IllegalArgumentException(context.getString(R.string.create_pdf_too_large)))
        }
        return try {
            when (kind) {
                PdfSourceKind.EXCEL -> {
                    office.convertXlsxToPdf(source, out, context)
                    Result.success(Unit)
                }
                PdfSourceKind.POWERPOINT -> {
                    office.convertPptxToPdf(source, out, "standard", context)
                    Result.success(Unit)
                }
                PdfSourceKind.IMAGE -> FileOutputStream(out).use { stream ->
                    imageConverter.imagesToPdf(context, listOf(Uri.fromFile(source)), stream, PageSize.A4)
                }.map { }

                PdfSourceKind.TEXT, PdfSourceKind.XML -> {
                    val text = withContext(Dispatchers.IO) { HtmlSupport.decodeText(source.readBytes()) }
                    textToPdf(context, text, out, monospace = true)
                }
                PdfSourceKind.WORD_LEGACY -> {
                    val text = withContext(Dispatchers.IO) { extractLegacyDocText(source) }
                    textToPdf(context, text, out, monospace = false)
                }

                PdfSourceKind.HTML -> {
                    val html = withContext(Dispatchers.IO) { HtmlSupport.decodeText(source.readBytes()) }
                    htmlToPdf(context, html, out)
                }
                PdfSourceKind.MARKDOWN -> {
                    val md = withContext(Dispatchers.IO) { HtmlSupport.decodeText(source.readBytes()) }
                    val html = HtmlSupport.document(MarkdownRenderer.toHtml(md), MarkdownRenderer.CSS)
                    htmlToPdf(context, html, out)
                }
                PdfSourceKind.SVG -> {
                    val bytes = withContext(Dispatchers.IO) { source.readBytes() }
                    // <img> never executes SVG scripts and cannot fetch external resources.
                    val body = "<img style=\"width:100%;height:auto\" src=\"${HtmlSupport.dataUri("image/svg+xml", bytes)}\">"
                    htmlToPdf(context, HtmlSupport.document(body, "body{margin:0}"), out)
                }
                PdfSourceKind.EML -> {
                    val bytes = withContext(Dispatchers.IO) { source.readBytes() }
                    val labels = MailRenderer.Labels(
                        subject = context.getString(R.string.create_pdf_mail_subject),
                        from = context.getString(R.string.create_pdf_mail_from),
                        to = context.getString(R.string.create_pdf_mail_to),
                        cc = context.getString(R.string.create_pdf_mail_cc),
                        date = context.getString(R.string.create_pdf_mail_date),
                        attachments = context.getString(R.string.create_pdf_mail_attachments),
                        noSubject = context.getString(R.string.create_pdf_mail_no_subject)
                    )
                    htmlToPdf(context, withContext(Dispatchers.Default) { MailRenderer.emlToHtml(bytes, labels) }, out)
                }
                PdfSourceKind.MHTML -> {
                    val bytes = withContext(Dispatchers.IO) { source.readBytes() }
                    htmlToPdf(context, withContext(Dispatchers.Default) { MailRenderer.mhtmlToHtml(bytes) }, out)
                }
                // DOCX is converted by the caller's dedicated pipeline.
                PdfSourceKind.WORD -> Result.failure(IllegalStateException("DOCX is handled separately"))
                else -> Result.failure(UnsupportedOperationException(context.getString(R.string.create_pdf_unsupported)))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            out.delete()
            Result.failure(if (e is Exception) e else RuntimeException(e))
        }
    }

    private suspend fun textToPdf(context: Context, text: String, out: File, monospace: Boolean): Result<Unit> {
        if (text.isBlank()) {
            return Result.failure(IllegalArgumentException(context.getString(R.string.create_pdf_empty)))
        }
        return TextPdfWriter.write(text, out, monospace).map { }
    }

    private suspend fun htmlToPdf(context: Context, html: String, out: File): Result<Unit> =
        FileOutputStream(out).use { stream ->
            htmlConverter.convertHtmlToPdf(context = context, htmlContent = html, outputStream = stream)
        }.map { }

    /** Text of a legacy binary .doc (formatting and images are not preserved). */
    private fun extractLegacyDocText(file: File): String =
        file.inputStream().use { input ->
            val doc = org.apache.poi.hwpf.HWPFDocument(input)
            try {
                org.apache.poi.hwpf.extractor.WordExtractor(doc).text
            } finally {
                try { doc.close() } catch (_: Exception) { }
            }
        }
}
