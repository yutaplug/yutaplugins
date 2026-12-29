package com.github.yutaplug.fixes.changelogs

import org.junit.Assert.assertEquals
import org.junit.Test

class ChangelogVersionsTest {
    @Test
    fun findsTheVersionAHeaderStartsWith() {
        assertEquals("1.2.56".length, ChangelogVersions.endIn("1.2.56"))
        assertEquals("1.2.56".length, ChangelogVersions.endIn("1.2.56 · December 29, 2026"))
        assertEquals("v1.0".length, ChangelogVersions.endIn("v1.0"))
        assertEquals("Aliucord 2.12.0".length, ChangelogVersions.endIn("Aliucord 2.12.0"))
    }

    @Test
    fun leavesOtherHeadersAlone() {
        assertEquals(0, ChangelogVersions.endIn("New features"))
        assertEquals(0, ChangelogVersions.endIn("Works with Android 5.0"))
        assertEquals(0, ChangelogVersions.endIn("3 fixes"))
    }
}
