// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

enum class IssueLevel { ERROR, WARNING, INFO }

enum class IssueCode {
    UNTERMINATED_STRING,    // arg: none
    UNTERMINATED_COMMENT,
    UNTERMINATED_TEMPLATE,
    UNEXPECTED_CLOSE,       // arg: the bracket
    MISMATCHED_CLOSE,       // arg: the bracket that was expected
    UNCLOSED_OPEN,          // arg: the bracket
    ASSIGN_IN_CONDITION,
    ES6_SYNTAX,             // arg: arrow function / template literal / class
    RISKY_API,              // arg: the name
    UNKNOWN_FIELD,          // arg: the field name
    DUPLICATE_FUNCTION,     // arg: the function name
    EMPTY_SCRIPT,
}

class ScriptIssue(val level: IssueLevel, val code: IssueCode, val arg: String?, val line: Int, val col: Int, val offset: Int)

class OutlineItem(val name: String, val line: Int, val offset: Int)

class LintResult(
    val issues: List<ScriptIssue>,
    val functions: List<OutlineItem>,
    val fieldRefs: List<OutlineItem>,
    val eventUses: List<OutlineItem>,
    val alerts: Int,
) {
    val errors: Int get() = issues.count { it.level == IssueLevel.ERROR }
    val warnings: Int get() = issues.count { it.level == IssueLevel.WARNING }
}

/**
 * A static check of PDF JavaScript. It reads the text, it never runs it: this app does not
 * execute scripts, for security. What it can tell is limited to how the code is put together
 * (unbalanced brackets, unfinished strings), calls that deserve a second look, and fields the
 * script names that the document does not have.
 */
object ScriptLint {

    // Calls that reach outside the document: network, files, other documents, the viewer's menus.
    private val RISKY_NAMES = setOf(
        "launchURL", "submitForm", "mailDoc", "mailForm", "execMenuItem", "readFileIntoStream",
        "exportDataObject", "importDataObject", "getURL", "openDoc", "saveAs", "importAnFDF",
        "importAnXFDF", "importTextData", "trustedFunction", "beginPriv", "newDoc",
    )
    private val RISKY_ROOTS = setOf("SOAP", "ADBC", "Net", "Collab", "Cloud")

    // After one of these a "/" starts a regular expression instead of dividing.
    private val REGEX_PRECEDERS = setOf(
        "(", ",", "=", ":", "[", "!", "&", "|", "?", "{", "}", ";", "+", "-", "*", "%", "<", ">", "~", "^",
        "==", "===", "!=", "!==", "&&", "||", "+=", "-=", "return", "typeof", "case", "in", "of", "delete", "void",
    )

    private val OPERATORS = listOf(
        ">>>=", "...", "===", "!==", "<<=", ">>=", ">>>", "&&=", "||=",
        "==", "!=", "<=", ">=", "&&", "||", "++", "--", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=",
        "<<", ">>", "=>",
    )

    private enum class T { IDENT, NUMBER, STRING, REGEX, PUNCT }

    private class Tok(val type: T, val text: String, val line: Int, val col: Int, val offset: Int)

    fun analyze(code: String, knownFields: Set<String>? = null): LintResult {
        val issues = ArrayList<ScriptIssue>()
        if (code.isBlank()) {
            issues.add(ScriptIssue(IssueLevel.INFO, IssueCode.EMPTY_SCRIPT, null, 1, 1, 0))
            return LintResult(issues, emptyList(), emptyList(), emptyList(), 0)
        }

        val toks = tokenize(code, issues)
        checkBrackets(toks, issues)
        checkConditions(toks, issues)

        val functions = ArrayList<OutlineItem>()
        val fieldRefs = ArrayList<OutlineItem>()
        val eventUses = ArrayList<OutlineItem>()
        var alerts = 0
        val seenFunctions = HashSet<String>()
        var sawEs6 = HashSet<String>()

        for ((i, t) in toks.withIndex()) {
            val prev = toks.getOrNull(i - 1)
            val next = toks.getOrNull(i + 1)
            val afterDot = prev != null && prev.type == T.PUNCT && prev.text == "."
            when (t.type) {
                T.IDENT -> {
                    if (t.text == "function" && next != null && next.type == T.IDENT) {
                        functions.add(OutlineItem(next.text, next.line, next.offset))
                        if (!seenFunctions.add(next.text)) {
                            issues.add(ScriptIssue(IssueLevel.WARNING, IssueCode.DUPLICATE_FUNCTION, next.text, next.line, next.col, next.offset))
                        }
                    }
                    if (t.text == "class" && !afterDot && next != null && next.type == T.IDENT && sawEs6.add("class")) {
                        issues.add(ScriptIssue(IssueLevel.WARNING, IssueCode.ES6_SYNTAX, "class", t.line, t.col, t.offset))
                    }
                    if (t.text == "eval" && !afterDot && next?.text == "(") {
                        issues.add(ScriptIssue(IssueLevel.WARNING, IssueCode.RISKY_API, "eval", t.line, t.col, t.offset))
                    } else if (t.text in RISKY_NAMES) {
                        issues.add(ScriptIssue(IssueLevel.WARNING, IssueCode.RISKY_API, t.text, t.line, t.col, t.offset))
                    } else if (!afterDot && t.text in RISKY_ROOTS && next?.text == ".") {
                        issues.add(ScriptIssue(IssueLevel.WARNING, IssueCode.RISKY_API, t.text, t.line, t.col, t.offset))
                    }
                    if (t.text == "getField" && next?.text == "(") {
                        val arg = toks.getOrNull(i + 2)
                        if (arg != null && arg.type == T.STRING) {
                            val name = unquote(arg.text)
                            fieldRefs.add(OutlineItem(name, arg.line, arg.offset))
                            if (knownFields != null && name !in knownFields) {
                                issues.add(ScriptIssue(IssueLevel.WARNING, IssueCode.UNKNOWN_FIELD, name, arg.line, arg.col, arg.offset))
                            }
                        }
                    }
                    if (t.text == "event" && next?.text == "." && toks.getOrNull(i + 2)?.type == T.IDENT) {
                        eventUses.add(OutlineItem("event." + toks[i + 2].text, t.line, t.offset))
                    }
                    if ((t.text == "alert" && prev?.text == "." && toks.getOrNull(i - 2)?.text == "app") ||
                        (t.text == "println" && prev?.text == "." && toks.getOrNull(i - 2)?.text == "console")
                    ) {
                        alerts++
                    }
                }
                T.PUNCT -> if (t.text == "=>" && sawEs6.add("arrow")) {
                    issues.add(ScriptIssue(IssueLevel.WARNING, IssueCode.ES6_SYNTAX, "arrow", t.line, t.col, t.offset))
                }
                else -> Unit
            }
        }
        if (code.contains('`') && sawEs6.add("template")) {
            val at = code.indexOf('`')
            val (line, col) = lineCol(code, at)
            issues.add(ScriptIssue(IssueLevel.WARNING, IssueCode.ES6_SYNTAX, "template", line, col, at))
        }

        issues.sortWith(compareBy({ it.offset }, { it.level.ordinal }))
        return LintResult(issues, functions, fieldRefs, eventUses, alerts)
    }

    // ---- Tokenizer ----------------------------------------------------------------------

    private fun tokenize(src: String, issues: MutableList<ScriptIssue>): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        var line = 1
        var lineStart = 0
        val n = src.length

        fun col(at: Int) = at - lineStart + 1

        while (i < n) {
            val c = src[i]
            if (c == '\n') { line++; i++; lineStart = i; continue }
            if (c.isWhitespace()) { i++; continue }

            // comments
            if (c == '/' && i + 1 < n && src[i + 1] == '/') {
                while (i < n && src[i] != '\n') i++
                continue
            }
            if (c == '/' && i + 1 < n && src[i + 1] == '*') {
                val startLine = line; val startCol = col(i); val startAt = i
                i += 2
                var closed = false
                while (i < n) {
                    if (src[i] == '*' && i + 1 < n && src[i + 1] == '/') { i += 2; closed = true; break }
                    if (src[i] == '\n') { line++; lineStart = i + 1 }
                    i++
                }
                if (!closed) issues.add(ScriptIssue(IssueLevel.ERROR, IssueCode.UNTERMINATED_COMMENT, null, startLine, startCol, startAt))
                continue
            }

            // strings
            if (c == '"' || c == '\'') {
                val start = i; val startLine = line; val startCol = col(i)
                i++
                var closed = false
                while (i < n) {
                    val d = src[i]
                    if (d == '\\' && i + 1 < n) {
                        if (src[i + 1] == '\n') { line++; lineStart = i + 2 }
                        i += 2
                        continue
                    }
                    if (d == c) { i++; closed = true; break }
                    if (d == '\n') break
                    i++
                }
                if (!closed) {
                    issues.add(ScriptIssue(IssueLevel.ERROR, IssueCode.UNTERMINATED_STRING, null, startLine, startCol, start))
                }
                out.add(Tok(T.STRING, src.substring(start, i), startLine, startCol, start))
                continue
            }
            if (c == '`') {
                val start = i; val startLine = line; val startCol = col(i)
                i++
                var closed = false
                while (i < n) {
                    val d = src[i]
                    if (d == '\\' && i + 1 < n) { i += 2; continue }
                    if (d == '\n') { line++; lineStart = i + 1 }
                    if (d == '`') { i++; closed = true; break }
                    i++
                }
                if (!closed) issues.add(ScriptIssue(IssueLevel.ERROR, IssueCode.UNTERMINATED_TEMPLATE, null, startLine, startCol, start))
                out.add(Tok(T.STRING, src.substring(start, i), startLine, startCol, start))
                continue
            }

            // numbers
            if (c.isDigit() || (c == '.' && i + 1 < n && src[i + 1].isDigit())) {
                val start = i
                val hex = c == '0' && i + 1 < n && (src[i + 1] == 'x' || src[i + 1] == 'X')
                i++
                while (i < n) {
                    val d = src[i]
                    if (d.isLetterOrDigit() || d == '.' || d == '_') { i++; continue }
                    if ((d == '+' || d == '-') && !hex && (src[i - 1] == 'e' || src[i - 1] == 'E')) { i++; continue }
                    break
                }
                out.add(Tok(T.NUMBER, src.substring(start, i), line, col(start), start))
                continue
            }

            // identifiers
            if (c.isLetter() || c == '_' || c == '$') {
                val start = i
                i++
                while (i < n && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == '$')) i++
                out.add(Tok(T.IDENT, src.substring(start, i), line, col(start), start))
                continue
            }

            // regular expression literal: only where an operand is expected
            if (c == '/') {
                val prev = out.lastOrNull()
                val operandExpected = prev == null ||
                    (prev.type == T.PUNCT && prev.text in REGEX_PRECEDERS) ||
                    (prev.type == T.IDENT && prev.text in REGEX_PRECEDERS)
                if (operandExpected) {
                    var j = i + 1
                    var inClass = false
                    var closed = false
                    while (j < n && src[j] != '\n') {
                        val d = src[j]
                        if (d == '\\') { j += 2; continue }
                        if (d == '[') inClass = true
                        else if (d == ']') inClass = false
                        else if (d == '/' && !inClass) { closed = true; break }
                        j++
                    }
                    if (closed) {
                        j++
                        while (j < n && src[j].isLetter()) j++
                        out.add(Tok(T.REGEX, src.substring(i, j), line, col(i), i))
                        i = j
                        continue
                    }
                }
            }

            // punctuation
            val op = OPERATORS.firstOrNull { src.startsWith(it, i) }
            val text = op ?: c.toString()
            out.add(Tok(T.PUNCT, text, line, col(i), i))
            i += text.length
        }
        return out
    }

    // ---- Structure ----------------------------------------------------------------------

    private fun checkBrackets(toks: List<Tok>, issues: MutableList<ScriptIssue>) {
        val stack = ArrayList<Tok>()
        val pairs = mapOf(')' to '(', ']' to '[', '}' to '{')
        val closers = mapOf('(' to ')', '[' to ']', '{' to '}')
        for (t in toks) {
            if (t.type != T.PUNCT || t.text.length != 1) continue
            val ch = t.text[0]
            when (ch) {
                '(', '[', '{' -> stack.add(t)
                ')', ']', '}' -> {
                    val top = stack.lastOrNull()
                    if (top == null) {
                        issues.add(ScriptIssue(IssueLevel.ERROR, IssueCode.UNEXPECTED_CLOSE, ch.toString(), t.line, t.col, t.offset))
                    } else if (top.text[0] != pairs.getValue(ch)) {
                        issues.add(
                            ScriptIssue(
                                IssueLevel.ERROR, IssueCode.MISMATCHED_CLOSE,
                                closers.getValue(top.text[0]).toString(), t.line, t.col, t.offset,
                            ),
                        )
                        // resynchronise on the opener this closer belongs to, when there is one
                        val match = stack.indexOfLast { it.text[0] == pairs.getValue(ch) }
                        if (match >= 0) while (stack.size > match) stack.removeAt(stack.size - 1)
                    } else {
                        stack.removeAt(stack.size - 1)
                    }
                }
            }
        }
        for (open in stack.take(5)) {
            issues.add(ScriptIssue(IssueLevel.ERROR, IssueCode.UNCLOSED_OPEN, open.text, open.line, open.col, open.offset))
        }
    }

    // "if (a = b)" is nearly always a typo for ==; "if ((a = b))" is the deliberate form.
    private fun checkConditions(toks: List<Tok>, issues: MutableList<ScriptIssue>) {
        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            if (t.type == T.IDENT && (t.text == "if" || t.text == "while") && toks.getOrNull(i + 1)?.text == "(") {
                var depth = 0
                var j = i + 1
                while (j < toks.size) {
                    val u = toks[j]
                    if (u.type == T.PUNCT) {
                        when (u.text) {
                            "(", "[", "{" -> depth++
                            ")", "]", "}" -> { depth--; if (depth == 0) break }
                            "=" -> if (depth == 1) {
                                issues.add(ScriptIssue(IssueLevel.WARNING, IssueCode.ASSIGN_IN_CONDITION, null, u.line, u.col, u.offset))
                            }
                        }
                    }
                    j++
                }
                i = j
            }
            i++
        }
    }

    // ---- Small helpers ------------------------------------------------------------------

    private fun unquote(s: String): String {
        if (s.length < 2) return s
        val body = s.substring(1, if (s.last() == s.first()) s.length - 1 else s.length)
        return body.replace("\\\"", "\"").replace("\\'", "'").replace("\\\\", "\\")
    }

    private fun lineCol(src: String, at: Int): Pair<Int, Int> {
        var line = 1
        var lineStart = 0
        for (k in 0 until at.coerceAtMost(src.length)) {
            if (src[k] == '\n') { line++; lineStart = k + 1 }
        }
        return line to (at - lineStart + 1)
    }
}
