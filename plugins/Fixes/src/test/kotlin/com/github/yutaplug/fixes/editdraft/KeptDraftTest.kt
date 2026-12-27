package com.github.yutaplug.fixes.editdraft

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeptDraftTest {
    private val saved = HashMap<Long, String>()
    private val draft = KeptDraft { channel, text -> saved[channel] = text }

    @Test
    fun givesTheTypedTextBackOnce() {
        draft.editStarts(message = 10, channel = 1, typed = "hello")
        assertEquals("hello", draft.editEnds(1))
        assertNull(draft.editEnds(1))
        assertEquals(emptyMap<Long, String>(), saved)
    }

    @Test
    fun givesNothingBackWhenNothingWasTyped() {
        draft.editStarts(message = 10, channel = 1, typed = "")
        assertNull(draft.editEnds(1))
    }

    @Test
    fun keepsTheFirstTextWhenAnotherMessageIsEdited() {
        draft.editStarts(message = 10, channel = 1, typed = "hello")
        draft.editStarts(message = 11, channel = 1, typed = "the first message's text")
        draft.editStarts(message = 11, channel = 1, typed = "the second message's text")
        assertEquals("hello", draft.editEnds(1))
    }

    @Test
    fun savesTheTextOfAChannelThatIsNotOpen() {
        draft.editStarts(message = 10, channel = 1, typed = "hello")
        assertNull(draft.editEnds(2))
        assertEquals(mapOf(1L to "hello"), saved)
    }

    @Test
    fun replacesTheLeftEditTextAlsoWhenNothingWasTyped() {
        draft.editStarts(message = 10, channel = 1, typed = "")
        assertNull(draft.editEnds(2))
        assertEquals(mapOf(1L to ""), saved)
    }

    @Test
    fun editingInAnotherChannelKeepsBothTexts() {
        draft.editStarts(message = 10, channel = 1, typed = "hello")
        draft.editStarts(message = 20, channel = 2, typed = "there")
        assertEquals(mapOf(1L to "hello"), saved)
        assertEquals("there", draft.editEnds(2))
    }
}
