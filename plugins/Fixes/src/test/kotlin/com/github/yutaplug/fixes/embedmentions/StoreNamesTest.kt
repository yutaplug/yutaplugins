package com.github.yutaplug.fixes.embedmentions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreNamesTest {
    /** Discord's Java code asks through the plain `Map` interface, with boxed ids. */
    @Test
    fun findsNamesThroughMap() {
        val names: Map<Long, String> = StoreNames { id -> if (id == 5L) "Red" else null }
        assertEquals("Red", names[java.lang.Long.valueOf(5)])
        assertTrue(names.containsKey(5L))
        assertNull(names[6L])
        assertFalse(names.containsKey(6L))
    }
}
