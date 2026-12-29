package com.github.yutaplug.fixes.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

class HeadingTextTest {
    @Test
    fun closingMarksAreHidden() {
        assertEquals("Title", withoutClosingMarks("Title #"))
        assertEquals("Title", withoutClosingMarks("Title ###"))
        assertEquals("Title", withoutClosingMarks("Title#"))
    }

    @Test
    fun otherMarksStay() {
        assertEquals("Title", withoutClosingMarks("Title"))
        assertEquals("We are #1", withoutClosingMarks("We are #1"))
        assertEquals("#tag here", withoutClosingMarks("#tag here"))
    }

    @Test
    fun onlyMarksKeepOne() {
        assertEquals("#", withoutClosingMarks("#"))
        assertEquals("#", withoutClosingMarks("##"))
    }
}
