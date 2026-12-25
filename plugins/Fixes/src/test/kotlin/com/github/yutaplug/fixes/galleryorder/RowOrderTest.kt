package com.github.yutaplug.fixes.galleryorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RowOrderTest {
    private fun order(vararg dates: Long): List<Int>? =
        RowOrder.of(dates.size) { dates[it] }?.let { order -> List(dates.size) { order.row(it) } }

    @Test
    fun rightAlready() {
        assertNull(order())
        assertNull(order(1798184453, 1798184437, 0))
    }

    @Test
    fun millisecondsGoWhereTheyBelong() {
        // Two from a real phone, then newer and older images.
        assertEquals(listOf(2, 3, 0, 1, 4), order(1798150488155, 1798150486407, 1798184453, 1798184437, 1798150000))
        // Each in a different place, also last and first.
        assertEquals(listOf(0, 3, 1, 4, 2), order(1798000005000, 1798000003000, 1798000001000, 1798000004, 1798000002))
    }

    @Test
    fun onlyMilliseconds() {
        assertEquals(listOf(0, 1), order(1798150488155, 1798150486407))
    }

    @Test
    fun microsecondsToo() {
        assertEquals(listOf(1, 2, 0), order(1798000001000000, 1798000003000, 1798000002))
    }

    @Test
    fun readsNoMoreThanNeeded() {
        val read = HashSet<Int>()
        RowOrder.of(100_000) { row ->
            read.add(row)
            if (row == 0) 1798000000500 else 1798000010L - row
        }
        assertEquals(11, read.size)
    }
}
