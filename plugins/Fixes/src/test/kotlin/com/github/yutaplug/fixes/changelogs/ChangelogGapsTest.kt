package com.github.yutaplug.fixes.changelogs

import org.junit.Assert.assertEquals
import org.junit.Test

class ChangelogGapsTest {
    private fun found(text: String, vararg versions: String): List<String> =
        ChangelogGaps.find(text, versions.map { text.indexOf(it) }.toHashSet()).map {
            (if (it.isVersion) "version " else "group ") + text.substring(it.start, it.end)
        }

    @Test
    fun separatesGroupsAndVersions() {
        val text = "1.2.61\nEssential:\nOne\nBackports:\nTwo\nThree\n1.2.60\nLayout:\nFour\nFixes:\nFive"
        assertEquals(
            listOf("group Backports:", "version 1.2.60", "group Fixes:"),
            found(text, "1.2.61", "1.2.60"),
        )
    }

    @Test
    fun leavesChangesTogether() {
        assertEquals(emptyList<String>(), found("1.0.1\nOne\nTwo: Backports:\nNote:\nThree", "1.0.1"))
        assertEquals(emptyList<String>(), found(""))
    }

    @Test
    fun nothingAboveTheFirstLine() {
        assertEquals(listOf("group Other:"), found("Essential:\nOne\nOther:\nTwo"))
    }
}
