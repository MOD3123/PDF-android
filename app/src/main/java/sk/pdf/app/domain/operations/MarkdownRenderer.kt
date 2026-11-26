// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

/**
 * Compact Markdown -> HTML renderer covering the commonly used CommonMark / GFM subset:
 * headings, paragraphs, emphasis, inline + fenced code, block quotes, (nested) lists,
 * task lists, tables, horizontal rules and links. All input is HTML-escaped first, so the
 * output cannot inject markup. Images are replaced with their alt text (the PDF is rendered
 * offline and sandboxed).
 */
object MarkdownRenderer {

    fun toHtml(markdown: String): String {
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        return renderBlocks(lines)
    }

    // ---- blocks ----------------------------------------------------------

    private val fence = Regex("^\\s{0,3}(```|~~~)\\s*([\\w+\\-#.]*)\\s*$")
    private val heading = Regex("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val hr = Regex("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$")
    private val quote = Regex("^\\s{0,3}>\\s?(.*)$")
    private val listItem = Regex("^(\\s*)([-+*]|\\d{1,9}[.)])\\s+(.*)$")
    private val tableSep = Regex("^\\s*\\|?\\s*:?-{1,}:?\\s*(\\|\\s*:?-{1,}:?\\s*)*\\|?\\s*$")
    private val setextH1 = Regex("^\\s{0,3}=+\\s*$")
    private val setextH2 = Regex("^\\s{0,3}-+\\s*$")

    private fun renderBlocks(lines: List<String>): String {
        val out = StringBuilder()
        var i = 0
        val para = ArrayList<String>()

        fun flushParagraph() {
            if (para.isNotEmpty()) {
                out.append("<p>").append(inline(para.joinToString("\n")).replace("\n", "<br>")).append("</p>\n")
                para.clear()
            }
        }

        while (i < lines.size) {
            val line = lines[i]

            if (line.isBlank()) { flushParagraph(); i++; continue }

            // fenced code
            val fenceMatch = fence.matchEntire(line)
            if (fenceMatch != null) {
                flushParagraph()
                val marker = fenceMatch.groupValues[1]
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(marker)) {
                    code.append(lines[i]).append('\n'); i++
                }
                i++ // closing fence
                out.append("<pre><code>").append(HtmlSupport.escape(code.toString().trimEnd('\n'))).append("</code></pre>\n")
                continue
            }

            // ATX heading
            val headingMatch = heading.matchEntire(line)
            if (headingMatch != null) {
                flushParagraph()
                val level = headingMatch.groupValues[1].length
                out.append("<h$level>").append(inline(headingMatch.groupValues[2])).append("</h$level>\n")
                i++
                continue
            }

            // horizontal rule
            if (hr.matches(line) && para.isEmpty()) { out.append("<hr>\n"); i++; continue }

            // setext heading (text followed by === or ---)
            if (para.size == 1 && (setextH1.matches(line) || setextH2.matches(line))) {
                val level = if (setextH1.matches(line)) 1 else 2
                out.append("<h$level>").append(inline(para[0])).append("</h$level>\n")
                para.clear(); i++; continue
            }
            if (hr.matches(line)) { flushParagraph(); out.append("<hr>\n"); i++; continue }

            // block quote
            if (quote.matches(line)) {
                flushParagraph()
                val inner = ArrayList<String>()
                while (i < lines.size && quote.matches(lines[i])) {
                    inner.add(quote.matchEntire(lines[i])!!.groupValues[1]); i++
                }
                out.append("<blockquote>").append(renderBlocks(inner)).append("</blockquote>\n")
                continue
            }

            // table: header row followed by separator row
            if (line.contains('|') && i + 1 < lines.size && tableSep.matches(lines[i + 1]) && lines[i + 1].contains('-')) {
                flushParagraph()
                val header = splitRow(line)
                val aligns = splitRow(lines[i + 1]).map {
                    val t = it.trim()
                    when {
                        t.startsWith(":") && t.endsWith(":") -> "center"
                        t.endsWith(":") -> "right"
                        else -> "left"
                    }
                }
                i += 2
                out.append("<table><thead><tr>")
                header.forEachIndexed { c, cell ->
                    out.append("<th style=\"text-align:${aligns.getOrElse(c) { "left" }}\">").append(inline(cell)).append("</th>")
                }
                out.append("</tr></thead><tbody>")
                while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) {
                    val row = splitRow(lines[i])
                    out.append("<tr>")
                    for (c in header.indices) {
                        out.append("<td style=\"text-align:${aligns.getOrElse(c) { "left" }}\">")
                            .append(inline(row.getOrElse(c) { "" })).append("</td>")
                    }
                    out.append("</tr>")
                    i++
                }
                out.append("</tbody></table>\n")
                continue
            }

            // list
            if (listItem.matches(line) && !hr.matches(line)) {
                flushParagraph()
                val (html, next) = renderList(lines, i)
                out.append(html); i = next
                continue
            }

            para.add(line.trim())
            i++
        }
        flushParagraph()
        return out.toString()
    }

    private fun renderList(lines: List<String>, start: Int): Pair<String, Int> {
        val first = listItem.matchEntire(lines[start])!!
        val baseIndent = first.groupValues[1].length
        val ordered = first.groupValues[2][0].isDigit()
        val tag = if (ordered) "ol" else "ul"
        val sb = StringBuilder("<$tag>\n")
        var i = start

        while (i < lines.size) {
            val m = listItem.matchEntire(lines[i]) ?: break
            val indent = m.groupValues[1].length
            if (indent < baseIndent || (indent == baseIndent && m.groupValues[2][0].isDigit() != ordered)) break
            if (indent > baseIndent) break

            var text = m.groupValues[3]
            val task = Regex("^\\[( |x|X)\\]\\s+(.*)$").matchEntire(text)
            val prefix = if (task != null) {
                text = task.groupValues[2]
                if (task.groupValues[1] == " ") "&#9744; " else "&#9745; "
            } else ""
            i++

            val nested = StringBuilder()
            val continuation = ArrayList<String>()
            while (i < lines.size) {
                val l = lines[i]
                val n = listItem.matchEntire(l)
                if (n != null && n.groupValues[1].length > baseIndent) {
                    val (html, next) = renderList(lines, i)
                    nested.append(html); i = next
                } else if (l.isNotBlank() && n == null && (l.startsWith("  ") || l.startsWith("\t"))) {
                    continuation.add(l.trim()); i++
                } else break
            }
            sb.append("<li>").append(prefix).append(inline((listOf(text) + continuation).joinToString(" ")))
                .append(nested).append("</li>\n")

            // blank lines between items of the same list are allowed
            var j = i
            while (j < lines.size && lines[j].isBlank()) j++
            if (j < lines.size && j != i && listItem.matches(lines[j]) &&
                listItem.matchEntire(lines[j])!!.groupValues[1].length == baseIndent
            ) i = j
        }
        sb.append("</$tag>\n")
        return sb.toString() to i
    }

    private fun splitRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
        return s.split(Regex("(?<!\\\\)\\|")).map { it.trim().replace("\\|", "|") }
    }

    // ---- inline ----------------------------------------------------------

    private fun inline(raw: String): String {
        var s = HtmlSupport.escape(raw)

        // Protect inline code first so its content is not touched by other rules.
        val codes = ArrayList<String>()
        s = Regex("(`+)(.+?)\\1").replace(s) { m ->
            codes.add("<code>${m.groupValues[2].trim()}</code>")
            "\u0000${codes.size - 1}\u0000"
        }

        // images -> alt text
        s = Regex("!\\[([^\\]]*)]\\(([^)]*)\\)").replace(s) { it.groupValues[1].ifEmpty { "[image]" } }
        // links
        s = Regex("\\[([^\\]]+)]\\(\\s*([^)\\s]+)(?:\\s+&quot;[^)]*&quot;)?\\s*\\)").replace(s) { m ->
            val url = m.groupValues[2]
            val safe = url.startsWith("http://") || url.startsWith("https://") ||
                url.startsWith("mailto:") || url.startsWith("#")
            if (safe) "<a href=\"$url\">${m.groupValues[1]}</a>" else m.groupValues[1]
        }
        // autolinks <https://...> (already escaped to &lt; &gt;)
        s = Regex("&lt;(https?://[^\\s&]+)&gt;").replace(s) { "<a href=\"${it.groupValues[1]}\">${it.groupValues[1]}</a>" }

        s = Regex("\\*\\*\\*(.+?)\\*\\*\\*").replace(s, "<strong><em>$1</em></strong>")
        s = Regex("\\*\\*(.+?)\\*\\*").replace(s, "<strong>$1</strong>")
        s = Regex("(?<![\\w])__(.+?)__(?![\\w])").replace(s, "<strong>$1</strong>")
        s = Regex("\\*(?!\\s)(.+?)(?<!\\s)\\*").replace(s, "<em>$1</em>")
        s = Regex("(?<![\\w])_(?!\\s)(.+?)(?<!\\s)_(?![\\w])").replace(s, "<em>$1</em>")
        s = Regex("~~(.+?)~~").replace(s, "<del>$1</del>")

        // backslash escapes
        s = Regex("\\\\([\\\\`*_{}\\[\\]()#+\\-.!|~])").replace(s, "$1")

        return Regex("\u0000(\\d+)\u0000").replace(s) { codes[it.groupValues[1].toInt()] }
    }

    /** CSS that makes the rendered Markdown look like a typical document. */
    const val CSS = """
        h1,h2{border-bottom:1px solid #ddd;padding-bottom:.25em}
        code{font-family:monospace;background:#f3f3f3;padding:1px 4px;border-radius:3px}
        pre{background:#f6f6f6;padding:10px;border-radius:4px}
        pre code{background:none;padding:0}
        blockquote{margin:0 0 0 4px;padding:0 12px;border-left:4px solid #ccc;color:#555}
        th,td{border:1px solid #ccc;padding:4px 8px}
        th{background:#f0f0f0}
        hr{border:0;border-top:1px solid #ccc}
        a{color:#0b57d0}
    """
}
