package com.github.yutaplug.fixes.changelogs

import com.github.yutaplug.fixes.changelogs.ChangelogColors.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChangelogColorsTest {
    @Test
    fun knowsHeadingsAndReplacedPlugins() {
        assertEquals(Part.HEADING, ChangelogColors.partOf("Backports:"))
        assertEquals(Part.REPLACES, ChangelogColors.partOf("(replaces PlayEmbeds, PlayableEmbeds and Fluff)"))
    }

    @Test
    fun leavesOtherBoldTextAlone() {
        assertNull(ChangelogColors.partOf("Note:"))
        assertNull(ChangelogColors.partOf("replaces Cards"))
    }
}
