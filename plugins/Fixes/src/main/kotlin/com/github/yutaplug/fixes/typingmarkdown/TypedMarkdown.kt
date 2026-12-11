package com.github.yutaplug.fixes.typingmarkdown

import com.github.yutaplug.fixes.linkparens.LinkEnds

/**
 * Finds the Markdown in text being typed, the way Discord will read it once sent: where each style applies, and which
 * characters are only syntax (shown faded). Plain Kotlin, so it can be tested without Android.
 *
 * - Code (```` ``` ```` blocks and `` ` `` spans) is found first; nothing inside it is Markdown.
 * - A backslash before a punctuation mark makes that mark plain text (`\*not italic\*`), as Discord does.
 * - Line starts: `#`, `##`, `###` headings, `-#` subtext and `>` quotes.
 * - Inline styles nest: `||spoiler||`, `**bold**`, `__underline__`, `~~strike~~`, `*italic*` and `_italic_`.
 */
internal object TypedMarkdown {
    /** The styles a [Mark] can have. Plain numbers, not an enum: an enum needs a newer Kotlin runtime in the tests. */
    object Style {
        const val BOLD = 1
        const val ITALIC = 2
        const val UNDERLINE = 3
        const val STRIKE = 4
        const val SPOILER = 5
        const val CODE = 6
        const val SYNTAX = 7
        const val HEADING_1 = 8
        const val HEADING_2 = 9
        const val HEADING_3 = 10
        const val SUBTEXT = 11
        const val LINK = 12

        private val names = arrayOf("", "BOLD", "ITALIC", "UNDERLINE", "STRIKE", "SPOILER", "CODE", "SYNTAX", "HEADING_1", "HEADING_2", "HEADING_3", "SUBTEXT", "LINK")

        fun name(style: Int) = names[style]
    }

    /** [style] from [start] (included) to [end] (not included). */
    class Mark(val start: Int, val end: Int, val style: Int) {
        override fun toString() = "${Style.name(style)}[$start,$end)"
    }

    /** Inline delimiters in the order they're tried: longer ones before the one-character ones they start with. */
    private val delimiters = arrayOf(
        "||" to Style.SPOILER,
        "**" to Style.BOLD,
        "__" to Style.UNDERLINE,
        "~~" to Style.STRIKE,
        "*" to Style.ITALIC,
        "_" to Style.ITALIC,
    )

    fun find(text: String): List<Mark> {
        val marks = ArrayList<Mark>()
        val code = BooleanArray(text.length)
        findCode(text, code, marks)
        findLinks(text, code, marks)
        findLineStarts(text, code, marks)
        Scan(text, code, marks).styles(0, text.length)
        return marks
    }

    /** Characters that a backslash makes plain. */
    private fun escapable(c: Char) = !c.isLetterOrDigit() && !Character.isWhitespace(c)

    private fun findCode(text: String, code: BooleanArray, marks: MutableList<Mark>) {
        var at = 0
        while (at < text.length) {
            val c = text[at]
            if (c == '\\' && at + 1 < text.length && escapable(text[at + 1])) {
                at += 2
                continue
            }
            if (c != '`') {
                at++
                continue
            }
            // ``` blocks, then `` and ` spans: the fence closes on the same run of backticks.
            val fence = when {
                text.startsWith("```", at) -> "```"
                text.startsWith("``", at) -> "``"
                else -> "`"
            }
            val close = text.indexOf(fence, at + fence.length)
            if (close < 0 || close == at + fence.length) {
                at += fence.length
                continue
            }
            marks.add(Mark(at, at + fence.length, Style.SYNTAX))
            marks.add(Mark(at + fence.length, close, Style.CODE))
            marks.add(Mark(close, close + fence.length, Style.SYNTAX))
            var i = at
            while (i < close + fence.length) code[i++] = true
            at = close + fence.length
        }
    }

    // Links, outside code. java.util.regex: Discord's stripped kotlin.text.Regex lacks what these need.

    /**
     * `[label](https://…)`: the address in `<>` runs to the ">", and without them it can hold parentheses that close
     * (a Wikipedia link), as sent messages read it (Links with parentheses).
     */
    private val maskedLink = java.util.regex.Pattern.compile(
        "\\[([^\\[\\]\\n]+)\\]\\((?:<https?://[^\\s<>]+>|https?://(?:\\([^\\s()]*\\)|[^\\s()<>])+)\\)",
    )

    /** `<https://…>`: a link without an embed. */
    private val angleLink = java.util.regex.Pattern.compile("<(https?://[^\\s<>]+)>")

    /** A bare link, up to the first space or "<"; [LinkEnds] trims what isn't part of it, the way sent messages do. */
    private val plainLink = java.util.regex.Pattern.compile("https?://[^\\s<]+")

    /**
     * Links, in Discord's link color: bare and `<…>` links, and the label of masked links (`[label](address)`), whose
     * brackets and address are faded like syntax. An address is taken out of the Markdown (marked like code), so an
     * `_` or `*` in it isn't read as italics, as Discord reads it.
     */
    private fun findLinks(text: String, code: BooleanArray, marks: MutableList<Mark>) {
        fun free(from: Int, to: Int): Boolean {
            var i = from
            while (i < to) if (code[i++]) return false
            return true
        }
        fun protect(from: Int, to: Int) {
            var i = from
            while (i < to) code[i++] = true
        }
        val masked = maskedLink.matcher(text)
        while (masked.find()) {
            if (!free(masked.start(), masked.end())) continue
            val labelStart = masked.start(1)
            val labelEnd = masked.end(1)
            marks.add(Mark(masked.start(), labelStart, Style.SYNTAX))
            marks.add(Mark(labelStart, labelEnd, Style.LINK))
            marks.add(Mark(labelEnd, masked.end(), Style.SYNTAX))
            // The label can still hold Markdown; the brackets and the address can't.
            protect(masked.start(), labelStart)
            protect(labelEnd, masked.end())
        }
        val angle = angleLink.matcher(text)
        while (angle.find()) {
            if (!free(angle.start(), angle.end())) continue
            marks.add(Mark(angle.start(), angle.start(1), Style.SYNTAX))
            marks.add(Mark(angle.start(1), angle.end(1), Style.LINK))
            marks.add(Mark(angle.end(1), angle.end(), Style.SYNTAX))
            protect(angle.start(), angle.end())
        }
        val plain = plainLink.matcher(text)
        while (plain.find()) {
            val start = plain.start()
            val end = LinkEnds.end(text, start, plain.end())
            // At least one character after "https://" (or "http://").
            if (end <= start + (if (text[start + 4] == 's') 8 else 7)) continue
            if (!free(start, end)) continue
            marks.add(Mark(start, end, Style.LINK))
            protect(start, end)
        }
    }

    private fun findLineStarts(text: String, code: BooleanArray, marks: MutableList<Mark>) {
        var line = 0
        while (line < text.length) {
            val next = text.indexOf('\n', line).let { if (it < 0) text.length else it }
            if (!code[line]) {
                val heading = when {
                    text.startsWith("### ", line) -> Style.HEADING_3 to 4
                    text.startsWith("## ", line) -> Style.HEADING_2 to 3
                    text.startsWith("# ", line) -> Style.HEADING_1 to 2
                    text.startsWith("-# ", line) -> Style.SUBTEXT to 3
                    else -> null
                }
                when {
                    heading != null && line + heading.second < next -> {
                        marks.add(Mark(line, line + heading.second, Style.SYNTAX))
                        marks.add(Mark(line + heading.second, next, heading.first))
                    }
                    text.startsWith(">>> ", line) -> marks.add(Mark(line, line + 4, Style.SYNTAX))
                    text.startsWith("> ", line) -> marks.add(Mark(line, line + 2, Style.SYNTAX))
                }
            }
            line = next + 1
        }
    }

    private class Scan(val text: String, val code: BooleanArray, val marks: MutableList<Mark>) {
        /** Finds the inline styles between [from] and [to], and inside each one found. */
        fun styles(from: Int, to: Int) {
            var at = from
            while (at < to) {
                if (code[at]) {
                    at++
                    continue
                }
                if (text[at] == '\\' && at + 1 < to && escapable(text[at + 1])) {
                    marks.add(Mark(at, at + 1, Style.SYNTAX))
                    at += 2
                    continue
                }
                var used = false
                for ((delimiter, style) in delimiters) {
                    if (!opens(delimiter, at, to)) continue
                    val close = closer(delimiter, at + delimiter.length, to)
                    if (close < 0) continue
                    marks.add(Mark(at, at + delimiter.length, Style.SYNTAX))
                    marks.add(Mark(at + delimiter.length, close, style))
                    marks.add(Mark(close, close + delimiter.length, Style.SYNTAX))
                    styles(at + delimiter.length, close)
                    at = close + delimiter.length
                    used = true
                    break
                }
                if (!used) at++
            }
        }

        private fun opens(delimiter: String, at: Int, to: Int): Boolean {
            val after = at + delimiter.length
            if (!text.startsWith(delimiter, at) || after >= to) return false
            // A style needs text right after its opening mark (spoilers may start with a space).
            if (delimiter != "||" && Character.isWhitespace(text[after])) return false
            // _italic_ only around whole words, so snake_case stays as typed.
            if (delimiter == "_" && at > 0 && text[at - 1].isLetterOrDigit()) return false
            return true
        }

        /** Where [delimiter] closes, searching from [from] up to [to], or -1. Escaped marks and code don't count. */
        private fun closer(delimiter: String, from: Int, to: Int): Int {
            val single = delimiter.length == 1
            var at = from
            while (at < to) {
                if (code[at]) {
                    at++
                    continue
                }
                if (text[at] == '\\' && at + 1 < to && escapable(text[at + 1])) {
                    at += 2
                    continue
                }
                if (!text.startsWith(delimiter, at) || at + delimiter.length > to) {
                    at++
                    continue
                }
                val doubled = at + 1 < to && text[at + 1] == delimiter[0]
                if (single && doubled) {
                    // A ** or __ inside *italic*: its own style, skipped over as a pair.
                    at += 2
                    continue
                }
                // ***bold italic***: the bold closes on the last two marks, leaving the first for the italic.
                if (!single && at + delimiter.length < to && text[at + delimiter.length] == delimiter[0]) {
                    at++
                    continue
                }
                if (at == from) {
                    at += delimiter.length
                    continue
                }
                if (delimiter != "||" && Character.isWhitespace(text[at - 1])) {
                    at++
                    continue
                }
                val end = at + delimiter.length
                if (delimiter == "_" && end < text.length && text[end].isLetterOrDigit()) {
                    at++
                    continue
                }
                return at
            }
            return -1
        }
    }
}
