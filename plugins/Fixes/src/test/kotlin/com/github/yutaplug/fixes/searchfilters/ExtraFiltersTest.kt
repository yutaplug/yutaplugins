package com.github.yutaplug.fixes.searchfilters

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ExtraFiltersTest {
    private val filters = ExtraFilters { null }

    private fun idAt(year: Int, month: Int, day: Int): Long {
        val time = Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day)
        }.timeInMillis
        return (time - 1420070400000L) shl 22
    }

    @Test
    fun takesFiltersOutOfTheText() {
        val params = ExtraParams()
        assertEquals("cute cat", filters.extract("cute pinned: true cat fileType:.PNG authortype: bot", params))
        assertEquals(listOf("true"), params.values["pinned"])
        assertEquals(listOf("png"), params.values["attachment_extension"])
        assertEquals(listOf("bot"), params.values["author_type"])
    }

    @Test
    fun quotedAndRepeatedValues() {
        val params = ExtraParams()
        val text = "fileName: \"my notes\" linkFrom: https://youtube.com/watch linkFrom: x.com"
        assertEquals("", filters.extract(text, params))
        assertEquals(listOf("my notes"), params.values["attachment_filename"])
        assertEquals(listOf("youtube.com", "x.com"), params.values["link_hostname"])
    }

    @Test
    fun datesCoverWholeDays() {
        val before = ExtraParams()
        filters.extract("before: 2026-03-02", before)
        assertEquals(listOf(idAt(2026, 3, 2).toString()), before.values["max_id"])
        assertNull(before.values["min_id"])
        val after = ExtraParams()
        filters.extract("after: 2026-03-02", after)
        assertEquals(listOf((idAt(2026, 3, 3) - 1).toString()), after.values["min_id"])
        val during = ExtraParams()
        filters.extract("during: 2026-12", during)
        assertEquals(listOf((idAt(2026, 12, 1) - 1).toString()), during.values["min_id"])
        assertEquals(listOf(idAt(2027, 1, 1).toString()), during.values["max_id"])
    }

    @Test
    fun wrongValuesStayText() {
        val params = ExtraParams()
        val text = "before: lunch after: 2026-02-31 pinned: maybe"
        assertEquals(text, filters.extract(text, params))
        assertTrue(params.values.isEmpty())
        assertFalse(filters.isValid(ExtraFilter.SORT, ""))
    }

    @Test
    fun sortsAndFindsTheOpenFilter() {
        val params = ExtraParams()
        assertEquals("cat", filters.extract("cat sort: oldest", params))
        assertEquals(SearchOrder.OLDEST, params.order)
        val open = filters.openIn("cat during: to")!!
        assertEquals(ExtraFilter.DURING, open.filter)
        assertEquals("to", open.value)
        assertEquals(4, open.start)
        assertNull(filters.openIn("during: today cat"))
        assertEquals("", filters.openIn("before:")!!.value)
    }

    @Test
    fun excludesKindsOfMessages() {
        val params = ExtraParams()
        assertEquals("cat", filters.extract("exclude: link cat exclude:Forward exclude: bot exclude: webhook", params))
        assertEquals(listOf("-link", "-snapshot"), params.values["has"])
        assertEquals(listOf("-bot", "-webhook"), params.values["author_type"])
        assertEquals("exclude: cats", filters.extract("exclude: cats", ExtraParams()))
        val spanish = ExtraFilters { if (it == "search_answer_has_link") "enlace" else null }
        val translated = ExtraParams()
        assertEquals("", spanish.extract("exclude: enlace exclude: link", translated))
        assertEquals(listOf("-link"), translated.values["has"])
    }

    @Test
    fun knowsWhenAFilterWaitsForItsValue() {
        assertTrue(filters.awaitsValue("exclude:"))
        assertTrue(filters.awaitsValue("cat exclude: "))
        assertFalse(filters.awaitsValue("exclude: link "))
        assertFalse(filters.awaitsValue("exclude"))
        assertFalse(filters.awaitsValue(""))
    }

    @Test
    fun readsUserIds() {
        assertEquals("123456789012345678", ExtraFilters.userId("123456789012345678"))
        assertEquals("123456789012345678", ExtraFilters.userId("<@123456789012345678>"))
        assertEquals("123456789012345678", ExtraFilters.userId("<@!123456789012345678>"))
        assertNull(ExtraFilters.userId("2026"))
        assertNull(ExtraFilters.userId("yuta"))
        assertNull(ExtraFilters.userId("<@123456789012345678"))
        assertNull(ExtraFilters.userId(""))
    }

    @Test
    fun translatedNamesWorkNextToEnglishOnes() {
        val words = mapOf("search_filter_before" to "avant", "search_shortcut_week" to "cette semaine")
        val french = ExtraFilters { words[it] }
        val params = ExtraParams()
        assertEquals("", french.extract("avant: 2026-01-01 after: \"cette semaine\"", params))
        assertTrue(params.values.containsKey("max_id"))
        assertTrue(params.values.containsKey("min_id"))
        assertEquals("\"cette semaine\"", ExtraFilters.quoted("cette semaine"))
    }
}
