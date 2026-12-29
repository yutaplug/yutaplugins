package com.github.yutaplug.fixes.updater

import org.junit.Assert.assertEquals
import org.junit.Test

class ChangelogsTest {
    private val grouped = "# 1.1.0\n**Essential:**\n* One\n* Two **(replaces X)**\n**Fixes:**\n* Three\n\n# 1.0.0\n* Old"

    @Test
    fun previewSkipsHeadings() {
        assertEquals(listOf("One", "Two **(replaces X)**", "Three"), Changelogs.preview(grouped, 3))
        // A change that starts with something bold is still a change.
        assertEquals(listOf("**Bold** change"), Changelogs.preview("* **Bold** change", 3))
    }
}
