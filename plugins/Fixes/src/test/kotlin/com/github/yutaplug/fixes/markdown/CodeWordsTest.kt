package com.github.yutaplug.fixes.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodeWordsTest {
    private fun words(language: String, code: String) =
        CodeWords.find(language, code)!!.map { "${it.part}:${code.substring(it.start, it.end)}" }

    @Test
    fun json() {
        assertEquals(
            listOf("LITERAL:\"a\\\"b\"", "LITERAL:-1.2e+5", "LITERAL:\"on\"", "LITERAL:\"none\""),
            words("JSON", "{\"a\\\"b\": -1.2e+5, \"on\": true, \"none\": null}"),
        )
        assertEquals(listOf("LITERAL:\"url\"", "LITERAL:\"https://x\"", "COMMENT:// hi"), words("jsonc", "\"url\": \"https://x\" // hi"))
    }

    @Test
    fun go() {
        assertEquals(
            listOf("KEYWORD:package", "COMMENT:// func", "KEYWORD:func", "FUNCTION:main", "LITERAL:3", "KEYWORD:for", "LITERAL:0"),
            words("go", "package main\n// func\nfunc main() {\n\tcount1 := 3\n\tfor i := 0; i < count1; i++ {"),
        )
        assertEquals(
            listOf("FUNCTION:Println", "LITERAL:\"hi\"", "TYPE:string", "LITERAL:`a\nb`", "LITERAL:'\\n'", "LITERAL:0xFF", "COMMENT:/* a\n* b */"),
            words("golang", "fmt.Println(\"hi\", string(x), `a\nb`, '\\n', 0xFF) /* a\n* b */"),
        )
    }

    @Test
    fun unfinishedCode() {
        assertEquals(listOf("LITERAL:\"abc"), words("json", "\"abc\n}"))
        assertEquals(1, words("go", "/*" + "* ".repeat(20000)).size)
        assertEquals(1, words("json", "\"" + "\\\\a".repeat(20000)).size)
    }

    @Test
    fun otherLanguagesAreLeftToDiscord() {
        assertNull(CodeWords.find("js", "const a"))
        assertNull(CodeWords.find(null, "{}"))
    }
}
