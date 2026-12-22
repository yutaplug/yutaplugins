package com.github.yutaplug.fixes.searchfilters

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterOrderTest {
    @Test
    fun theSavedOrderIsKept() {
        val order = FilterOrder.ALL.reversed()
        val saved = FilterOrder.of(order, listOf("in"))
        assertEquals(order, saved.order)
        assertEquals(0, saved.rankOf("sort"))
        assertTrue("in" in saved.more)
    }

    @Test
    fun aFilterAddedLaterGoesBehindItsUsualNeighbor() {
        val before = FilterOrder.ALL.filter { it != "exclude" && it != "linkFrom" }
        val saved = FilterOrder.of(listOf("linkFrom") + before, emptyList())
        assertEquals(listOf("linkFrom", "exclude", "from"), saved.order.take(3))
    }

    @Test
    fun aFilterThatIsGoneIsDropped() {
        assertEquals(FilterOrder.ALL, FilterOrder.of(listOf("lunch") + FilterOrder.ALL, emptyList()).order)
    }
}
