package com.github.yutaplug.fixes

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.util.ConcurrentModificationException
import java.util.function.Function

class ResourceIdsTest {
    /** Looks an id up while another thread adds one, like when the app crashed. */
    private fun lookUpWhileAdding(ids: HashMap<String, Int>): Int =
        ids.computeIfAbsent(
            "name",
            Function {
                val other = Thread { ids.computeIfAbsent("other", Function { 2 }) }
                other.start()
                other.join()
                1
            },
        )

    @Test fun plainMapThrows() {
        try {
            lookUpWhileAdding(HashMap())
        } catch (e: ConcurrentModificationException) {
            return
        }
        fail("A plain map is safe here, so ResourceIds isn't needed")
    }

    @Test fun keepsBothIds() {
        val ids = ResourceIds()
        assertEquals(1, lookUpWhileAdding(ids))
        assertEquals(1, ids.computeIfAbsent("name", Function { 3 }))
        assertEquals(2, ids.computeIfAbsent("other", Function { 3 }))
    }
}
