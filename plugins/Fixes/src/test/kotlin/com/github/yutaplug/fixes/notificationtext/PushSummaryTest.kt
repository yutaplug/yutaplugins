package com.github.yutaplug.fixes.notificationtext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushSummaryTest {
    private fun summary(message: String?, vararg more: Pair<String, String>): String? {
        val push = HashMap<String, String>()
        if (message != null) push["message"] = message
        for ((key, value) in more) push[key] = value
        return PushSummary(push) { kind, _ -> if (kind == "#") "general" else null }.build()
    }

    @Test
    fun embed() {
        val text = summary(
            """{"embeds":[{"type":"rich","author":{"name":"Now playing"},"title":null,
            "description":"**[Song](https://last.fm/a_(b)) **\nBy *Some_Artist_Name*\n\n-# 5 plays",
            "fields":[{"name":"Album","value":"`Best of`"},{"name":"\u200b","value":"__more__"}],"footer":{"text":"no"}}]}""",
        )
        assertTrue(text, text!!.startsWith("Now playing\nSong"))
        assertTrue(text, text.endsWith("\nBy Some_Artist_Name\n5 plays\nAlbum: Best of\nmore"))
    }

    @Test
    fun tags() {
        val text = summary(
            """{"mentions":[{"id":"852892297661906993","username":"a","global_name":"Ann"}],"embeds":[{"description":
            "<@852892297661906993> <@!852892297661906994> <#852892297661906993> <@&852892297661906993> <:hi:852892297661906993> </play song:852892297661906993> ||secret||"}]}""",
        )
        assertEquals("@Ann @someone #general @role :hi: /play song (spoiler)", text)
    }

    @Test
    fun components() {
        assertEquals(
            "Title\nInside\nMore",
            summary(
                """{"components":[{"type":17,"components":[{"type":10,"content":"## Title"},{"type":9,"components":
                [{"type":10,"content":"Inside"}],"accessory":{"type":11}}]},{"type":24,"items":[{"label":"More"}]}]}""",
            ),
        )
        assertEquals("Sent media", summary("""{"components":[{"type":17,"components":[{"type":12,"items":[{}]}]}]}"""))
    }

    @Test
    fun others() {
        assertEquals("Poll: Which?", summary(null, "poll_question" to "Which?"))
        assertEquals("Sent a sticker: Wave", summary("""{"sticker_items":[{"id":"1","name":"Wave"}]}"""))
        assertEquals("Sent 3 images", summary(null, "image_count" to "3"))
        assertEquals("Sent an image", summary("""{"embeds":[{"type":"image","image":{"url":"x"}}]}"""))
    }

    @Test
    fun nothing() {
        assertNull(summary(null))
        assertNull(summary("not json"))
        assertNull(summary("""{"embeds":[{}],"components":[]}"""))
        assertNull(summary("""{"embeds":[{"title":"Hidden"}]}""", "is_spoiler_channel" to "true"))
    }

    @Test
    fun long() {
        val text = summary("""{"embeds":[{"title":"T","description":"${"a".repeat(4000)}"},{"title":"Next"}]}""")!!
        assertEquals(601, text.length)
    }
}
