package com.github.yutaplug.fixes.fakenitro

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Fixes makes every fix before it gives them their logger and patcher, so one that uses those while it's being made
 * keeps the whole plugin from loading.
 */
class FakeNitroCreationTest {
    @Test
    fun madeWithoutPlugin() {
        assertEquals("NitroSpoof", FakeEmojisFix().id)
        assertEquals("FakeStickers", FakeStickersFix().id)
        assertEquals("UserPFP", UserPfpFix().id)
        assertEquals("UserBG", UserBgFix().id)
        assertEquals("NitroSources", SourceLabelsFix().id)
    }
}
