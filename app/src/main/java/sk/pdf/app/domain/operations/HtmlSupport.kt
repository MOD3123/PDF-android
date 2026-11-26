// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import android.util.Base64
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Small helpers shared by the "anything to PDF" converters.
 */
object HtmlSupport {

    /** Strict policy for untrusted markup (e-mails, MHTML, Markdown, SVG): no scripts, no network. */
    private const val STRICT_CSP =
        "default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:"

    private val BASE_CSS = """
        body{font-family:sans-serif;font-size:14px;line-height:1.45;color:#111;margin:24px;word-wrap:break-word;overflow-wrap:anywhere}
        img{max-width:100%;height:auto}
        table{border-collapse:collapse;max-width:100%}
        pre{white-space:pre-wrap;word-wrap:break-word}
    """.trimIndent()

    fun escape(text: String): String {
        val sb = StringBuilder(text.length + 16)
        for (c in text) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Wraps a body fragment into a complete, strictly sandboxed HTML document. */
    fun document(bodyHtml: String, extraCss: String = ""): String = """
        <!DOCTYPE html>
        <html><head><meta charset="utf-8">
        <meta http-equiv="Content-Security-Policy" content="$STRICT_CSP">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>$BASE_CSS$extraCss</style></head>
        <body>$bodyHtml</body></html>
    """.trimIndent()

    /**
     * Makes an existing (untrusted) HTML document safe to render: injects the strict CSP,
     * removes script-like elements and inline event handlers.
     */
    fun sandbox(html: String): String {
        var out = html
        out = out.replace(Regex("(?is)<script\\b.*?</script\\s*>"), "")
        out = out.replace(Regex("(?is)<(iframe|object|embed|frame|frameset)\\b.*?(</\\1\\s*>|/>|>)"), "")
        out = out.replace(Regex("(?i)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)"), "")
        out = out.replace(Regex("(?i)(href|src)\\s*=\\s*([\"'])\\s*javascript:[^\"']*\\2"), "$1=\"#\"")

        val cspTag = "<meta http-equiv=\"Content-Security-Policy\" content=\"$STRICT_CSP\">"
        val headOpen = Regex("(?i)<head\\b[^>]*>").find(out)
        out = if (headOpen != null) {
            out.substring(0, headOpen.range.last + 1) + cspTag + out.substring(headOpen.range.last + 1)
        } else {
            val htmlOpen = Regex("(?i)<html\\b[^>]*>").find(out)
            if (htmlOpen != null) {
                out.substring(0, htmlOpen.range.last + 1) + "<head>$cspTag</head>" +
                    out.substring(htmlOpen.range.last + 1)
            } else {
                "<html><head><meta charset=\"utf-8\">$cspTag<style>$BASE_CSS</style></head><body>$out</body></html>"
            }
        }
        return out
    }

    fun dataUri(mime: String, bytes: ByteArray): String =
        "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)

    // ---- text decoding ---------------------------------------------------

    /**
     * Decodes bytes of unknown encoding: BOM -> declared HTML/XML charset -> strict UTF-8 ->
     * windows-1250 (Central European, the sensible legacy default for Slovak/Czech text).
     */
    fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }

        sniffDeclaredCharset(bytes)?.let { declared ->
            return String(bytes, declared)
        }

        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            try {
                String(bytes, Charset.forName("windows-1250"))
            } catch (_: Exception) {
                String(bytes, Charsets.ISO_8859_1)
            }
        }
    }

    private val metaCharset = Regex("(?i)<meta[^>]+charset\\s*=\\s*[\"']?\\s*([\\w\\-:.]+)")
    private val xmlEncoding = Regex("(?i)^\\s*<\\?xml[^>]+encoding\\s*=\\s*[\"']([\\w\\-:.]+)[\"']")

    private fun sniffDeclaredCharset(bytes: ByteArray): Charset? {
        val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
        val name = metaCharset.find(head)?.groupValues?.get(1)
            ?: xmlEncoding.find(head)?.groupValues?.get(1)
            ?: return null
        return try { Charset.forName(name) } catch (_: Exception) { null }
    }
}
