package com.github.yutaplug.fixes.markdown

import java.util.regex.Pattern

/** What a colored piece of code is; each has a color in Discord's own code blocks. */
internal enum class CodePart { COMMENT, LITERAL, KEYWORD, TYPE, FUNCTION }

/** A colored piece of code, from [start] up to [end]. */
internal class CodeWord(val part: CodePart, val start: Int, val end: Int)

/** Finds what to color in JSON and Go, the same parts as Discord's desktop app. */
internal object CodeWords {
    // The repeats never give back what they took, so a string that isn't closed can't make the search slow.
    private const val COMMENT = "//[^\\n]*+|/\\*(?:[^*]++|\\*(?!/))*+(?:\\*/)?"
    private const val STRING = "\"[^\"\\\\\\n]*+(?:\\\\.[^\"\\\\\\n]*+)*+\"?"

    private val json = Pattern.compile("($COMMENT)|($STRING|-?\\b\\d++(?:\\.\\d++)?(?:[eE][+-]?\\d++)?)")

    private val go = Pattern.compile(
        "($COMMENT)" +
            "|($STRING|`[^`]*+`?|'[^'\\\\\\n]*+(?:\\\\.[^'\\\\\\n]*+)*+'?" +
            "|\\b0[xXbBoO][0-9a-fA-F_]++|\\b\\d[\\d_]*+(?:\\.\\d[\\d_]*+)?(?:[eE][+-]?\\d++)?i?)" +
            "|([\\p{L}_][\\p{L}\\p{N}_]*+)",
    )

    private val goKeywords = setOf(
        "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough", "for", "func", "go",
        "goto", "if", "import", "interface", "map", "package", "range", "return", "select", "struct", "switch", "type",
        "var",
    )

    private val goTypes = setOf(
        "any", "bool", "byte", "comparable", "complex64", "complex128", "error", "float32", "float64", "int", "int8",
        "int16", "int32", "int64", "rune", "string", "uint", "uint8", "uint16", "uint32", "uint64", "uintptr",
    )

    /** The pieces of [code] to color, in order, or null when [language] isn't one of these. */
    fun find(language: String?, code: String): List<CodeWord>? = when (language?.lowercase()) {
        "json", "jsonc", "json5", "jsonp" -> search(json, code)
        "go", "golang" -> search(go, code)
        else -> null
    }

    private fun search(pattern: Pattern, code: String): List<CodeWord> {
        val words = ArrayList<CodeWord>()
        val found = pattern.matcher(code)
        while (found.find()) {
            val part = when {
                found.group(1) != null -> CodePart.COMMENT
                found.group(2) != null -> CodePart.LITERAL
                else -> goWord(found.group(), code, found.end()) ?: continue
            }
            words.add(CodeWord(part, found.start(), found.end()))
        }
        return words
    }

    private fun goWord(word: String, code: String, end: Int): CodePart? = when {
        word in goKeywords -> CodePart.KEYWORD
        word in goTypes -> CodePart.TYPE
        end < code.length && code[end] == '(' -> CodePart.FUNCTION
        else -> null
    }
}
