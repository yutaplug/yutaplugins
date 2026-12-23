package com.github.yutaplug.fixes.fakenitro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaLinksTest {
    private val still = "https://cdn.discordapp.com/emojis/859801776232202280.webp?size=48&name=cat"
    private val moving = "https://cdn.discordapp.com/emojis/392938283556143104.gif?size=48&name=wave"

    private fun send(text: String) = MediaLinks.emojisToLinks(text) { id, _ -> id != 111111111111111111L }

    private fun read(text: String) = MediaLinks.linksToEmojis(text, HashSet())

    @Test
    fun sending() {
        assertEquals(still, send(" <:cat:859801776232202280> "))
        assertEquals("hi [cat]($still) [wave]($moving)!", send("hi <:cat:859801776232202280> <a:wave:392938283556143104>!"))
        assertEquals("<:own:111111111111111111> [cat]($still)", send("<:own:111111111111111111> <:cat:859801776232202280>"))
        for (same in listOf("hi", "a < b: c", "<:own:111111111111111111>", "`<:cat:859801776232202280>`", "```\n<:cat:859801776232202280>\n```", "\\<:cat:859801776232202280>")) {
            assertEquals(same, send(same))
        }
    }

    @Test
    fun sendingWithOptions() {
        val sent = MediaLinks.emojisToLinks("hi <:cat:859801776232202280>", 96, true) { _, _ -> true }
        assertEquals("hi [\u2800](https://cdn.discordapp.com/emojis/859801776232202280.webp?size=96&name=cat)", sent)
        // The emoji's name comes back from the link, not from its text.
        assertEquals("hi <:cat:859801776232202280>", read(sent))
        val found = ArrayList<MediaLinks.FoundSticker>()
        MediaLinks.takeStickers(MediaLinks.stickerLink(1228092333061443654L, MediaLinks.Kind.ANIMATED, "x", 320), found)
        assertEquals(MediaLinks.Kind.ANIMATED, found[0].kind)
    }

    @Test
    fun sendingPlainLinks() {
        fun plain(text: String) = MediaLinks.emojisToLinks(text, plain = true) { _, _ -> true }
        val cat = "<:cat:859801776232202280>"
        val wave = "<a:wave:392938283556143104>"
        assertEquals(still, plain(cat))
        assertEquals("hi $still there", plain("hi $cat there"))
        // Nothing may touch a link, or it becomes a part of it.
        assertEquals("hi $still $moving !", plain("hi$cat$wave!"))
        assertEquals("|| $still ||", plain("||$cat||"))
        assertEquals("$still\n$moving", plain("$cat\n$wave"))
        assertEquals("hi $cat $wave !", read(plain("hi$cat$wave!")))
        assertEquals("|| $cat ||", read(plain("||$cat||")))
    }

    @Test
    fun reading() {
        assertEquals("<:cat:859801776232202280>", read(still))
        assertEquals("hi <:cat:859801776232202280> <a:wave:392938283556143104>!", read("hi [cat]($still) [wave]($moving)!"))
        assertEquals("||<:cat:859801776232202280>||", read("||[cat]($still)||"))
        assertEquals("<:emoji:859801776232202280>", read("[look here](https://cdn.discordapp.com/emojis/859801776232202280.png)"))
        assertEquals("<a:x:859801776232202280>", read("[:x:](https://media.discordapp.net/emojis/859801776232202280.webp?animated=true)"))
        assertNull(read("<$still>"))
        assertNull(read("`$still`"))
        assertNull(read("https://cdn.discordapp.com/attachments/1/2/emojis.png"))
    }

    @Test
    fun stickers() {
        val found = ArrayList<MediaLinks.FoundSticker>()
        val link = MediaLinks.stickerLink(1228092333061443654L, MediaLinks.Kind.ANIMATED, "Big & cat")
        assertEquals("hello", MediaLinks.takeStickers("hello\n$link", found))
        assertEquals(1, found.size)
        assertEquals("Big & cat", found[0].name)
        assertEquals(MediaLinks.Kind.ANIMATED, found[0].kind)
        assertEquals("", MediaLinks.takeStickers(MediaLinks.stickerLink(1228092333061443654L, MediaLinks.Kind.GIF, "x"), found))
        assertEquals(MediaLinks.Kind.GIF, found[1].kind)
        assertNull(MediaLinks.takeStickers("nothing here", ArrayList()))
        assertNull(MediaLinks.takeStickers("||$link||", ArrayList()))
    }
}
