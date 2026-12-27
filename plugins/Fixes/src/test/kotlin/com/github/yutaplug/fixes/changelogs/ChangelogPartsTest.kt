package com.github.yutaplug.fixes.changelogs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangelogPartsTest {
    private val bullet = "* " + "word ".repeat(40).trim()

    private fun changelog(versions: Int, bullets: Int, date: String = ""): String {
        val text = StringBuilder()
        var version = versions
        while (version > 0) {
            text.append("# 1.0.").append(version).append(date).append('\n')
            repeat(bullets) { text.append(bullet).append('\n') }
            text.append('\n')
            version--
        }
        return text.toString().trim()
    }

    @Test
    fun shortOnesStayWhole() {
        assertEquals(listOf("# 1.0.0\n* One"), ChangelogParts.split("# 1.0.0\n* One"))
        assertEquals(listOf(""), ChangelogParts.split(""))
    }

    @Test
    fun nothingIsLost() {
        val text = changelog(90, 7)
        val parts = ChangelogParts.split(text)
        assertTrue(parts.size > 10)
        assertTrue(parts.all { it.startsWith("# 1.0.") && it.length < 5_000 })
        assertEquals(text, parts.joinToString("\n\n"))
    }

    @Test
    fun cutsAtBulletsWithoutHeaders() {
        val text = changelog(1, 200)
        val parts = ChangelogParts.split(text)
        assertTrue(parts.size > 1 && parts.all { it.length < 7_000 })
        assertEquals(text, parts.joinToString("\n"))
    }

    @Test
    fun datesDontMoveTheCuts() {
        val plain = ChangelogParts.split(changelog(90, 3))
        val dated = ChangelogParts.split(changelog(90, 3, " · Dec 27, 2026"))
        assertEquals(plain, dated.map { it.replace(" · Dec 27, 2026", "") })
    }
}
