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

    @Test
    fun namesEveryVersion() {
        val dated = "# 1.1.0 · Dec 31, 2026\n**Essential:**\n* One\n\n# 1.0.0\n* Old"
        assertEquals(
            "# Fixes 1.1.0 · Dec 31, 2026\n**Essential:**\n* One\n\n# Fixes 1.0.0\n* Old",
            Changelogs.named("Fixes", "1.1.0", dated) { "unused" },
        )
    }

    @Test
    fun namesTheInstalledVersionWhenItIsMissing() {
        assertEquals("# A 2.0.0 · today\n* One", Changelogs.named("A", "2.0.0", "# Changes\n* One") { "today" })
        assertEquals(
            "# A 2.0.0\n${Changelogs.NONE}\n\n# A 1.0.0\n* Old",
            Changelogs.named("A", "2.0.0", "# v1.0.0\n* Old") { null },
        )
    }
}
