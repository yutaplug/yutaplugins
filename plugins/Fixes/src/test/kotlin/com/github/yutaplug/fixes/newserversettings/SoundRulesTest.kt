package com.github.yutaplug.fixes.newserversettings

import com.github.yutaplug.fixes.newserversettings.sounds.ServerSound
import com.github.yutaplug.fixes.newserversettings.sounds.SoundRules
import com.github.yutaplug.fixes.newserversettings.sounds.SoundRules.Kind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class SoundRulesTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun tellsWhatAFileIs() {
        assertEquals(Kind.OGG, SoundRules.kindOf("OggS....".toByteArray()))
        assertEquals(Kind.MP3, SoundRules.kindOf("ID3.....".toByteArray()))
        assertEquals(Kind.MP3, SoundRules.kindOf(bytes(0xFF, 0xFB, 0x90, 0x00)))
        assertEquals(Kind.MP3, SoundRules.kindOf(bytes(0xFF, 0xF3, 0x90, 0x00)))
        // AAC
        assertEquals(Kind.OTHER, SoundRules.kindOf(bytes(0xFF, 0xF1, 0x50, 0x80)))
        assertEquals(Kind.OTHER, SoundRules.kindOf("RIFF....WAVE".toByteArray()))
        assertEquals(Kind.OTHER, SoundRules.kindOf(bytes(0xFF)))
        assertEquals(Kind.OTHER, SoundRules.kindOf(ByteArray(0)))
    }

    @Test
    fun countsTheSlots() {
        assertEquals(8, SoundRules.slotsOf(JSONObject("{}")))
        assertEquals(24, SoundRules.slotsOf(JSONObject("""{"premium_tier":1,"premium_features":null}""")))
        assertEquals(48, SoundRules.slotsOf(JSONObject("""{"premium_tier":3,"features":["COMMUNITY"]}""")))
        assertEquals(18, SoundRules.slotsOf(JSONObject("""{"premium_tier":3,"premium_features":{"additional_sound_slots":10}}""")))
        assertEquals(200, SoundRules.slotsOf(JSONObject("""{"premium_tier":1,"features":["NEWS","MORE_SOUNDBOARD"]}""")))
    }

    @Test
    fun namesASoundAfterItsFile() {
        assertEquals("air horn", SoundRules.nameOf("air horn.mp3"))
        assertEquals("v1.2", SoundRules.nameOf("v1.2.ogg"))
        assertEquals(".mp3", SoundRules.nameOf(".mp3"))
        assertEquals("", SoundRules.nameOf(""))
        assertEquals(32, SoundRules.nameOf("a".repeat(50) + ".mp3").length)
    }

    @Test
    fun readsASound() {
        val normal = ServerSound.read(
            JSONObject("""{"sound_id":"5","name":"hi","volume":0.29,"emoji_id":null,"emoji_name":"😀","user":{"id":"7"}}"""),
        )
        assertEquals(5L, normal.id)
        assertEquals(29, normal.volume)
        assertEquals(0L, normal.emojiId)
        assertEquals("😀", normal.emoji)
        assertEquals(7L, normal.authorId)
        val custom = ServerSound.read(JSONObject("""{"sound_id":"5","emoji_id":"9","emoji_name":null}"""), JSONObject("""{"id":"3"}"""))
        assertEquals(9L, custom.emojiId)
        assertEquals("", custom.emoji)
        assertEquals(100, custom.volume)
        assertEquals(3L, custom.authorId)
    }
}
