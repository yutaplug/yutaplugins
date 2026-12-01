package com.github.yutaplug.fixes.typingmarkdown

import com.github.yutaplug.fixes.typingmarkdown.TypedMarkdown.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TypedMarkdownTest {
    /** The styled parts as "STYLE:text", leaving out the faded syntax marks. */
    private fun styled(text: String): List<String> = TypedMarkdown.find(text)
        .filter { it.style != Style.SYNTAX }
        .sortedWith(compareBy({ it.start }, { it.end }))
        .map { "${Style.name(it.style)}:${text.substring(it.start, it.end)}" }

    @Test
    fun basicStyles() {
        assertEquals(listOf("BOLD:a"), styled("**a**"))
        assertEquals(listOf("ITALIC:a"), styled("*a*"))
        assertEquals(listOf("UNDERLINE:a"), styled("__a__"))
        assertEquals(listOf("STRIKE:a"), styled("~~a~~"))
        assertEquals(listOf("SPOILER:a"), styled("||a||"))
        assertEquals(listOf("CODE:a"), styled("`a`"))
    }

    @Test
    fun escapedMarksArePlain() {
        // The case lenk's plugin got wrong: \*this\* isn't italic.
        assertEquals(emptyList<String>(), styled("\\*this\\*"))
        assertEquals(emptyList<String>(), styled("\\*\\*not bold\\*\\*"))
        assertEquals(listOf("ITALIC:a \\* b"), styled("*a \\* b*"))
    }

    @Test
    fun nothingInsideCode() {
        assertEquals(listOf("CODE:**a**"), styled("`**a**`"))
        assertEquals(listOf("CODE:x\n*y*\n"), styled("```x\n*y*\n```"))
    }

    @Test
    fun nesting() {
        assertEquals(listOf("BOLD:*a*", "ITALIC:a"), styled("***a***"))
        assertEquals(listOf("ITALIC:a **b** c", "BOLD:b"), styled("*a **b** c*"))
    }

    @Test
    fun notStyles() {
        assertEquals(emptyList<String>(), styled("snake_case_name"))
        assertEquals(emptyList<String>(), styled("2 * 3 * 4"))
        assertEquals(emptyList<String>(), styled("**"))
        assertEquals(emptyList<String>(), styled("unfinished *italic"))
    }

    @Test
    fun lineStarts() {
        assertEquals(listOf("HEADING_1:Title"), styled("# Title"))
        assertEquals(listOf("HEADING_2:Title"), styled("## Title"))
        assertEquals(listOf("SUBTEXT:small"), styled("-# small"))
        val quote = TypedMarkdown.find("> quoted")
        assertTrue(quote.any { it.style == Style.SYNTAX && it.start == 0 && it.end == 2 })
    }

    @Test
    fun links() {
        assertEquals(listOf("LINK:https://tenor.com/view/a-gif-39354"), styled("https://tenor.com/view/a-gif-39354"))
        assertEquals(listOf("LINK:https://a.com/x"), styled("see https://a.com/x."))
        assertEquals(listOf("LINK:https://a.com"), styled("<https://a.com>"))
        assertEquals(listOf("LINK:docs"), styled("[docs](https://a.com/page)"))
        assertEquals(listOf("LINK:**docs**", "BOLD:docs"), styled("[**docs**](https://a.com)"))
    }

    @Test
    fun linksKeepTheirUnderscores() {
        // Discord doesn't read the _ in a link as italics.
        assertEquals(listOf("LINK:https://a.com/_x_"), styled("https://a.com/_x_"))
    }

    @Test
    fun noLinksInCode() {
        assertEquals(listOf("CODE:https://a.com"), styled("`https://a.com`"))
    }
}
