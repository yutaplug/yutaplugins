package com.github.yutaplug.fixes.profileboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentTextsTest {
    private val hour = 3_600_000L

    @Test
    fun agoChangesUnitsLikeTheWebClient() {
        assertEquals("0s ago", RecentTexts.ago(-5))
        assertEquals("5m ago", RecentTexts.ago(5 * 60_000L))
        assertEquals("11h ago", RecentTexts.ago(11 * hour))
        assertEquals("1d ago", RecentTexts.ago(12 * hour))
        assertEquals("8d ago", RecentTexts.ago(8 * 24 * hour))
        assertEquals("2w ago", RecentTexts.ago(14 * 24 * hour))
        assertEquals("1mo ago", RecentTexts.ago(30 * 24 * hour))
    }

    @Test
    fun returningCountsMonthsThenDays() {
        val then = RecentTexts.timeIn("2026-01-01T00:00:00.123000+00:00")!!
        assertEquals("Returning after 3 months", RecentTexts.returning("2026-01-01T00:00:00+00:00", then + 95 * 24 * hour))
        assertEquals("Returning after 1 day", RecentTexts.returning("2026-01-01T00:00:00+00:00", then + 30 * hour))
        assertNull(RecentTexts.returning("soon", then))
    }
}
