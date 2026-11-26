// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import java.util.Locale

/**
 * Turns .eml and .mhtml/.mht files into a self-contained, sandboxed HTML string
 * (inline images embedded as data: URIs, scripts and remote content removed).
 */
object MailRenderer {

    /** Labels are passed in so the caller can localise them. */
    class Labels(
        val subject: String,
        val from: String,
        val to: String,
        val cc: String,
        val date: String,
        val attachments: String,
        val noSubject: String
    )

    // ---- EML -------------------------------------------------------------

    fun emlToHtml(bytes: ByteArray, labels: Labels): String {
        val root = MimeParser.parse(bytes)
        val flat = flatten(root)

        val htmlPart = flat.lastOrNull { it.mimeType == "text/html" && !it.isAttachment }
        val textPart = flat.lastOrNull { it.mimeType == "text/plain" && !it.isAttachment }
        val resources = resourceMap(flat)

        val bodyHtml = when {
            htmlPart != null -> HtmlSupport.sandbox(inlineResources(htmlPart.text(), resources))
                .let { bodyOf(it) }
            textPart != null -> "<pre>${HtmlSupport.escape(textPart.text())}</pre>"
            else -> ""
        }

        val attachments = flat.filter { part ->
            !part.isMultipart && part !== htmlPart && part !== textPart &&
                (part.isAttachment || (part.fileName != null && part.contentId == null))
        }

        val sb = StringBuilder()
        sb.append("<table class=\"hdr\">")
        fun row(label: String, value: String?) {
            if (!value.isNullOrBlank()) {
                sb.append("<tr><th>").append(HtmlSupport.escape(label)).append("</th><td>")
                    .append(HtmlSupport.escape(MimeParser.decodeWords(value))).append("</td></tr>")
            }
        }
        val subject = root.headers["subject"]?.let { MimeParser.decodeWords(it) }
        sb.append("<tr><th>").append(HtmlSupport.escape(labels.subject)).append("</th><td><b>")
            .append(HtmlSupport.escape(subject?.takeIf { it.isNotBlank() } ?: labels.noSubject))
            .append("</b></td></tr>")
        row(labels.from, root.headers["from"])
        row(labels.to, root.headers["to"])
        row(labels.cc, root.headers["cc"])
        row(labels.date, root.headers["date"])
        if (attachments.isNotEmpty()) {
            val names = attachments.joinToString(", ") { part ->
                "${part.fileName ?: part.mimeType} (${formatSize(part.body.size)})"
            }
            row(labels.attachments, names)
        }
        sb.append("</table><hr>")
        sb.append(bodyHtml)

        return HtmlSupport.document(sb.toString(), EML_CSS)
    }

    private const val EML_CSS = """
        .hdr{margin-bottom:8px}
        .hdr th{text-align:left;vertical-align:top;padding:2px 12px 2px 0;color:#555;white-space:nowrap}
        .hdr td{padding:2px 0}
    """

    // ---- MHTML -----------------------------------------------------------

    fun mhtmlToHtml(bytes: ByteArray): String {
        val root = MimeParser.parse(bytes)
        val flat = flatten(root)
        val htmlPart = flat.firstOrNull { it.mimeType == "text/html" }
            ?: flat.firstOrNull { it.mimeType == "application/xhtml+xml" }
            ?: return HtmlSupport.document("<pre>${HtmlSupport.escape(root.text())}</pre>")
        val resources = resourceMap(flat.filter { it !== htmlPart })
        return HtmlSupport.sandbox(inlineResources(htmlPart.text(), resources))
    }

    // ---- shared ----------------------------------------------------------

    private fun flatten(part: MimePart): List<MimePart> =
        if (part.isMultipart) part.children.flatMap { flatten(it) } else listOf(part)

    /** Content-ID / Content-Location -> part, for images, stylesheets and fonts. */
    private fun resourceMap(parts: List<MimePart>): Map<String, MimePart> {
        val map = HashMap<String, MimePart>()
        for (p in parts) {
            val usable = p.mimeType.startsWith("image/") || p.mimeType == "text/css" || p.mimeType.startsWith("font/")
            if (!usable) continue
            p.contentId?.let { map["cid:$it"] = p }
            p.contentLocation?.let { map[it] = p }
        }
        return map
    }

    private val attrUrl = Regex("(?i)\\b(src|background|poster)\\s*=\\s*([\"'])(.*?)\\2")
    private val linkCss = Regex("(?is)<link\\b[^>]*>")
    private val cssUrl = Regex("(?i)url\\(\\s*(['\"]?)(.*?)\\1\\s*\\)")

    private fun inlineResources(html: String, resources: Map<String, MimePart>): String {
        if (resources.isEmpty()) return html

        fun lookup(url: String): MimePart? {
            val u = url.trim().replace("&amp;", "&")
            return resources[u]
        }

        fun toDataUri(part: MimePart): String? =
            if (part.mimeType.startsWith("image/") || part.mimeType.startsWith("font/")) {
                HtmlSupport.dataUri(part.mimeType, part.body)
            } else null

        // external stylesheets -> inline <style>
        var out = linkCss.replace(html) { m ->
            val tag = m.value
            if (!tag.contains("stylesheet", ignoreCase = true)) return@replace ""
            val href = Regex("(?i)href\\s*=\\s*([\"'])(.*?)\\1").find(tag)?.groupValues?.get(2)
            val css = href?.let { lookup(it) }?.takeIf { it.mimeType == "text/css" }
            if (css != null) "<style>${rewriteCssUrls(css.text(), resources)}</style>" else ""
        }

        // src/background attributes
        out = attrUrl.replace(out) { m ->
            val part = lookup(m.groupValues[3])
            val data = part?.let { toDataUri(it) }
            if (data != null) "${m.groupValues[1]}=\"$data\"" else m.value
        }

        // url(...) inside inline <style> blocks and style="" attributes
        out = rewriteCssUrls(out, resources)
        return out
    }

    private fun rewriteCssUrls(css: String, resources: Map<String, MimePart>): String =
        cssUrl.replace(css) { m ->
            val url = m.groupValues[2]
            if (url.startsWith("data:")) return@replace m.value
            val part = resources[url.trim()]
            if (part != null && (part.mimeType.startsWith("image/") || part.mimeType.startsWith("font/"))) {
                "url(${HtmlSupport.dataUri(part.mimeType, part.body)})"
            } else m.value
        }

    /** Returns only the inner content of <body> when the fragment is a full document. */
    private fun bodyOf(html: String): String {
        val open = Regex("(?is)<body\\b[^>]*>").find(html)
        val styles = Regex("(?is)<style\\b.*?</style>").findAll(html).joinToString("") { it.value }
        val inner = if (open != null) {
            val end = html.lastIndexOf("</body", ignoreCase = true).let { if (it < 0) html.length else it }
            html.substring(open.range.last + 1, maxOf(end, open.range.last + 1))
        } else html
        return styles + inner
    }

    private fun formatSize(bytes: Int): String = when {
        bytes >= 1_048_576 -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
