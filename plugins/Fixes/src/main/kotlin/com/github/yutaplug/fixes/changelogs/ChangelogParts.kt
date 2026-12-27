package com.github.yutaplug.fixes.changelogs

/** Cuts a long changelog into parts that [ChangelogScreen] shows one after another. */
internal object ChangelogParts {
    /** A part ends at the first version header after this many characters: about a phone screen of text. */
    private const val ENOUGH = 2_500

    /** Without a header for this long, it ends at the next bullet point instead. */
    private const val TOO_MUCH = 6_000

    /**
     * [text]'s parts, in order, without the blank lines between them. Headers don't count towards a part's length, so
     * the same changelog is cut at the same places with and without release dates in its headers.
     */
    fun split(text: String): List<String> {
        val parts = ArrayList<String>()
        var partStart = 0
        var length = 0
        var lineStart = 0
        while (lineStart < text.length) {
            val newline = text.indexOf('\n', lineStart)
            val lineEnd = if (newline < 0) text.length else newline
            val isHeader = text[lineStart] == '#'
            if (isHeader && length >= ENOUGH || text[lineStart] == '*' && length >= TOO_MUCH) {
                parts.add(text.substring(partStart, lineStart).trim())
                partStart = lineStart
                length = 0
            }
            if (!isHeader) length += lineEnd - lineStart
            lineStart = lineEnd + 1
        }
        parts.add(text.substring(partStart).trim())
        return parts
    }
}
