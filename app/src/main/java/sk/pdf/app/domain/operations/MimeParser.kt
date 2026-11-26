// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/**
 * Minimal, dependency-free RFC 822 / MIME parser used for .eml and .mhtml files.
 *
 * It handles nested multipart messages, base64 / quoted-printable transfer
 * encodings, RFC 2047 encoded header words and header folding. It is NOT a
 * complete mail library - it only extracts what is needed to render a message.
 */
class MimePart(
    val headers: Map<String, String>,
    val body: ByteArray,
    val children: List<MimePart>
) {
    private val contentType: String get() = headers["content-type"].orEmpty()

    /** Lower-case "type/subtype", defaulting to text/plain. */
    val mimeType: String
        get() = contentType.substringBefore(';').trim().lowercase().ifEmpty { "text/plain" }

    val isMultipart: Boolean get() = mimeType.startsWith("multipart/")

    val charset: Charset
        get() = MimeParser.charsetOf(MimeParser.param(contentType, "charset"))

    val contentId: String?
        get() = headers["content-id"]?.trim()?.removePrefix("<")?.removeSuffix(">")?.takeIf { it.isNotEmpty() }

    val contentLocation: String?
        get() = headers["content-location"]?.trim()?.takeIf { it.isNotEmpty() }

    val isAttachment: Boolean
        get() = headers["content-disposition"].orEmpty().trim().lowercase().startsWith("attachment")

    val fileName: String?
        get() {
            val disp = headers["content-disposition"].orEmpty()
            val raw = MimeParser.param(disp, "filename")
                ?: MimeParser.param(contentType, "name")
            return raw?.let { MimeParser.decodeWords(it) }?.takeIf { it.isNotBlank() }
        }

    /** Body decoded to text using the part's declared charset. */
    fun text(): String = String(body, charset)
}

object MimeParser {

    private const val MAX_DEPTH = 12

    fun parse(bytes: ByteArray): MimePart = parsePart(bytes, 0)

    private fun parsePart(bytes: ByteArray, depth: Int): MimePart {
        val (headerBytes, bodyBytes) = splitHeaderBody(bytes)
        val headers = parseHeaders(String(headerBytes, Charsets.ISO_8859_1))
        val contentType = headers["content-type"].orEmpty()
        val type = contentType.substringBefore(';').trim().lowercase()
        val encoding = headers["content-transfer-encoding"].orEmpty().trim().lowercase()

        if (type.startsWith("multipart/") && depth < MAX_DEPTH) {
            val boundary = param(contentType, "boundary")
            if (!boundary.isNullOrEmpty()) {
                val children = splitMultipart(bodyBytes, boundary).map { parsePart(it, depth + 1) }
                return MimePart(headers, ByteArray(0), children)
            }
        }
        return MimePart(headers, decodeBody(bodyBytes, encoding), emptyList())
    }

    // ---- structure -------------------------------------------------------

    private fun splitHeaderBody(bytes: ByteArray): Pair<ByteArray, ByteArray> {
        var i = 0
        // Tolerate leading blank lines (some exporters emit them).
        while (i < bytes.size && (bytes[i] == '\r'.code.toByte() || bytes[i] == '\n'.code.toByte())) i++
        var j = i
        while (j < bytes.size) {
            if (bytes[j] == '\n'.code.toByte()) {
                val next = j + 1
                if (next < bytes.size && bytes[next] == '\n'.code.toByte()) {
                    return bytes.copyOfRange(i, j) to bytes.copyOfRange(next + 1, bytes.size)
                }
                if (next + 1 < bytes.size && bytes[next] == '\r'.code.toByte() &&
                    bytes[next + 1] == '\n'.code.toByte()
                ) {
                    return bytes.copyOfRange(i, j) to bytes.copyOfRange(next + 2, bytes.size)
                }
            }
            j++
        }
        // No blank line: everything is header, empty body.
        return bytes.copyOfRange(i, bytes.size) to ByteArray(0)
    }

    private fun parseHeaders(raw: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var currentName: String? = null
        val currentValue = StringBuilder()

        fun flush() {
            val name = currentName ?: return
            // First occurrence wins (Received etc. repeat; the ones we need don't).
            if (name !in result) result[name] = currentValue.toString().trim()
            currentName = null
            currentValue.setLength(0)
        }

        for (line in raw.split("\n")) {
            val l = line.trimEnd('\r')
            if (l.isEmpty()) continue
            if ((l[0] == ' ' || l[0] == '\t') && currentName != null) {
                currentValue.append(' ').append(l.trim()) // folded header
            } else {
                flush()
                val colon = l.indexOf(':')
                if (colon > 0) {
                    currentName = l.substring(0, colon).trim().lowercase()
                    currentValue.append(l.substring(colon + 1).trim())
                }
            }
        }
        flush()
        return result
    }

    /**
     * Splits a multipart body on its boundary. Works on an ISO-8859-1 view of the
     * bytes (a lossless 1:1 mapping) so binary parts survive unchanged.
     */
    private fun splitMultipart(body: ByteArray, boundary: String): List<ByteArray> {
        val text = String(body, Charsets.ISO_8859_1)
        val marker = "--$boundary"
        val parts = ArrayList<ByteArray>()

        var pos = text.indexOf(marker)
        while (pos >= 0) {
            val afterMarker = pos + marker.length
            if (text.startsWith("--", afterMarker)) break // closing delimiter

            // Skip the rest of the boundary line.
            var start = text.indexOf('\n', afterMarker)
            if (start < 0) break
            start += 1

            var next = text.indexOf("\n$marker", start - 1)
            val end: Int
            if (next < 0) {
                end = text.length
            } else {
                end = if (next > start && text[next - 1] == '\r') next - 1 else next
                next += 1
            }
            if (end >= start) {
                parts.add(text.substring(start, end).toByteArray(Charsets.ISO_8859_1))
            }
            if (next < 0) break
            pos = next
        }
        return parts
    }

    // ---- transfer encodings ---------------------------------------------

    private fun decodeBody(body: ByteArray, encoding: String): ByteArray = when (encoding) {
        "base64" -> try {
            Base64.decode(body, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            body
        }
        "quoted-printable" -> decodeQuotedPrintable(body)
        else -> body
    }

    fun decodeQuotedPrintable(input: ByteArray, headerMode: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream(input.size)
        var i = 0
        while (i < input.size) {
            val c = input[i].toInt() and 0xFF
            when {
                c == '='.code -> {
                    if (i + 1 < input.size && input[i + 1] == '\n'.code.toByte()) {
                        i += 2 // soft line break (LF)
                    } else if (i + 2 < input.size && input[i + 1] == '\r'.code.toByte() &&
                        input[i + 2] == '\n'.code.toByte()
                    ) {
                        i += 3 // soft line break (CRLF)
                    } else if (i + 2 < input.size) {
                        val hi = Character.digit(input[i + 1].toInt().toChar(), 16)
                        val lo = Character.digit(input[i + 2].toInt().toChar(), 16)
                        if (hi >= 0 && lo >= 0) {
                            out.write(hi * 16 + lo)
                            i += 3
                        } else {
                            out.write(c); i++
                        }
                    } else {
                        out.write(c); i++
                    }
                }
                headerMode && c == '_'.code -> { out.write(' '.code); i++ }
                else -> { out.write(c); i++ }
            }
        }
        return out.toByteArray()
    }

    // ---- header helpers --------------------------------------------------

    /** Extracts a parameter such as boundary="..." or charset=utf-8 (also RFC 2231 filename*=). */
    fun param(headerValue: String?, name: String): String? {
        if (headerValue.isNullOrEmpty()) return null
        val regex = Regex(
            "(?:^|;)\\s*${Regex.escape(name)}\\*?\\s*=\\s*(\"([^\"]*)\"|[^;\\s]*)",
            RegexOption.IGNORE_CASE
        )
        val match = regex.find(headerValue) ?: return null
        val value = match.groupValues[2].ifEmpty { match.groupValues[1].trim('"') }
        if (value.isEmpty()) return null
        // RFC 2231: charset'lang'percent-encoded
        if (value.count { it == '\'' } >= 2 && headerValue.contains("$name*", ignoreCase = true)) {
            val charset = charsetOf(value.substringBefore('\''))
            val encoded = value.substringAfter('\'').substringAfter('\'')
            return try {
                java.net.URLDecoder.decode(encoded.replace("+", "%2B"), charset.name())
            } catch (_: Exception) {
                encoded
            }
        }
        return value
    }

    fun charsetOf(name: String?): Charset = try {
        if (name.isNullOrBlank()) Charsets.UTF_8 else Charset.forName(name.trim().trim('"'))
    } catch (_: Exception) {
        Charsets.UTF_8
    }

    private val encodedWord = Regex("=\\?([^?]+)\\?([bBqQ])\\?([^?]*)\\?=")

    /** Decodes RFC 2047 "=?utf-8?B?...?=" words inside a header value. */
    fun decodeWords(value: String): String {
        if (!value.contains("=?")) return value
        val sb = StringBuilder()
        var last = 0
        var previousWasEncoded = false
        for (m in encodedWord.findAll(value)) {
            val gap = value.substring(last, m.range.first)
            // Whitespace between two adjacent encoded words is not significant.
            if (!(previousWasEncoded && gap.isBlank())) sb.append(gap)
            val charset = charsetOf(m.groupValues[1].substringBefore('*'))
            val data = m.groupValues[3]
            val decoded = try {
                if (m.groupValues[2].equals("B", true)) {
                    String(Base64.decode(data, Base64.DEFAULT), charset)
                } else {
                    String(decodeQuotedPrintable(data.toByteArray(Charsets.ISO_8859_1), true), charset)
                }
            } catch (_: Exception) {
                m.value
            }
            sb.append(decoded)
            last = m.range.last + 1
            previousWasEncoded = true
        }
        sb.append(value.substring(last))
        return sb.toString()
    }
}
