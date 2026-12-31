package com.github.yutaplug.fixes.fakenitro

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileSourcesTest {
    private fun pick(own: String?, other: String?) = ProfileSources.pick(ProfilePart.BANNER, 1L, own, other)

    @After
    fun forget() = ProfileSources.stop()

    @Test
    fun `discord's comes first until it's switched`() {
        assertEquals("own", pick("own", "other"))
        assertEquals("other", pick(null, "other"))
        ProfileSources.switch(ProfilePart.BANNER, 1L)
        assertEquals("other", pick("own", "other"))
        assertNull(pick(null, "other"))
        ProfileSources.switch(ProfilePart.BANNER, 1L)
        assertEquals("own", pick("own", "other"))
    }

    @Test
    fun `without another version it's always discord's`() {
        ProfileSources.switch(ProfilePart.BANNER, 1L)
        assertEquals("own", pick("own", null))
        assertNull(pick(null, null))
    }

    @Test
    fun `it's per person and part, until the profile closes`() {
        ProfileSources.switch(ProfilePart.BANNER, 1L)
        assertFalse(ProfileSources.isSwitched(ProfilePart.BANNER, 2L))
        assertFalse(ProfileSources.isSwitched(ProfilePart.COLORS, 1L))
        ProfileSources.forget(1L)
        assertFalse(ProfileSources.isSwitched(ProfilePart.BANNER, 1L))
    }
}
