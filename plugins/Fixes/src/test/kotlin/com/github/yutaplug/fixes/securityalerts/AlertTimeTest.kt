package com.github.yutaplug.fixes.securityalerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertTimeTest {
    @Test
    fun `Discord's forms of a time are read`() {
        val expected = 1692138333000L
        assertEquals(expected, AlertTime.millis("2023-08-15 22:25:33.184657+00:00"))
        assertEquals(expected, AlertTime.millis("2023-08-15T22:25:33Z"))
        assertEquals(expected, AlertTime.millis("2023-08-16T00:25:33+0200"))
        assertEquals(expected, AlertTime.millis("2023-08-15T17:25:33.1-05:00"))
        assertNull(AlertTime.millis(""))
        assertNull(AlertTime.millis("tomorrow"))
    }

    @Test
    fun `written times are read back`() {
        assertEquals("2023-08-15T22:25:33.250Z", AlertTime.write(1692138333250L))
        assertEquals(1692138333000L, AlertTime.millis(AlertTime.write(1692138333250L)))
    }
}
