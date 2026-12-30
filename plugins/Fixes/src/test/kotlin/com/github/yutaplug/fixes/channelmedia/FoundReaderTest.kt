package com.github.yutaplug.fixes.channelmedia

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoundReaderTest {
    private val proxy = "https://media.discordapp.net/attachments/1/2"

    private fun message(rest: String) = JSONObject(
        """{"id":"1100000000000000000","channel_id":"5","author":{"id":"7","username":"yuta","global_name":null,"avatar":null,"discriminator":"0"},$rest}""",
    )

    private fun read(tab: MediaTab, rest: String) = FoundReader.read(tab, message(rest))

    private fun file(name: String, more: String) =
        """{"id":"2","filename":"$name","size":10,"url":"https://cdn.discordapp.com/attachments/1/2/$name","proxy_url":"$proxy/$name"$more}"""

    @Test
    fun attachmentsAreSortedByKind() {
        val files = listOf(
            file("a.png", ""","width":10,"height":20"""),
            file("SPOILER_b.mp4", ""","width":10,"height":20"""),
            file("c.txt", ""),
            file("d.svg", ""","width":10,"height":20,"content_type":"image/svg+xml""""),
        ).joinToString(",", "\"attachments\":[", "]")
        val media = read(MediaTab.MEDIA, files)
        assertEquals(listOf("a.png", "SPOILER_b.mp4"), media.map { it.title })
        assertEquals(listOf(FoundKind.PICTURE, FoundKind.VIDEO), media.map { it.kind })
        assertFalse(media[0].isCovered)
        assertTrue(media[1].isCovered)
        assertEquals("yuta", media[0].message.sender.name)

        val all = read(MediaTab.FILES, files)
        assertEquals(4, all.size)
        assertEquals("https://cdn.discordapp.com/attachments/1/2/c.txt", all[2].file)
        assertNull(all[2].picture)
    }

    @Test
    fun embedsWithMedia() {
        val embeds = """"content":"||https://a.b/hidden.png||","embeds":[
            {"type":"image","url":"https://a.b/hidden.png","thumbnail":{"url":"https://a.b/hidden.png","proxy_url":"https://images-ext-1.discordapp.net/external/x/hidden.png","width":4,"height":3}},
            {"type":"gifv","url":"https://tenor.com/view/x","thumbnail":{"proxy_url":"https://images-ext-1.discordapp.net/x.png","width":4,"height":3},"video":{"url":"https://media.tenor.com/x.mp4","width":40,"height":30}},
            {"type":"video","title":"Song","url":"https://www.youtube.com/watch?v=1","thumbnail":{"proxy_url":"https://images-ext-1.discordapp.net/y.jpg","width":4,"height":3},"video":{"url":"https://www.youtube.com/embed/1","width":1280,"height":720}},
            {"type":"article","url":"https://news.site","thumbnail":{"proxy_url":"https://images-ext-1.discordapp.net/z.jpg","width":4,"height":3}},
            {"type":"rich","description":"text"}]"""
        val found = read(MediaTab.MEDIA, embeds)
        assertEquals(listOf(FoundKind.PICTURE, FoundKind.GIF, FoundKind.SITE_VIDEO), found.map { it.kind })
        assertTrue(found[0].isCovered)
        assertTrue(found[1].canView)
        assertEquals("https://media.tenor.com/x.mp4", found[1].file)
        assertEquals(40, found[1].width)
        assertFalse(found[2].canView)
        assertNull(found[2].file)
    }

    @Test
    fun forwardsAndLayouts() {
        val picture = file("a.png", ""","width":10,"height":20""")
        assertEquals(1, read(MediaTab.MEDIA, """"message_snapshots":[{"message":{"content":"","attachments":[$picture]}}]""").size)
        val gallery = """"components":[{"type":17,"components":[{"type":12,"items":[
            {"media":{"url":"https://a.b/c.png","proxy_url":"https://images-ext-1.discordapp.net/c.png","width":5,"height":5},"spoiler":true}]}]}]"""
        val laidOut = read(MediaTab.MEDIA, gallery)
        assertEquals("c.png", laidOut.single().title)
        assertTrue(laidOut.single().isCovered)
    }

    @Test
    fun linksInText() {
        fun links(text: String) = FoundReader.linksIn(text)
        assertEquals(listOf("https://a.b/c"), links("see https://a.b/c, or https://a.b/c."))
        assertEquals(listOf("https://a.b/c"), links("||https://a.b/c||"))
        assertEquals(listOf("https://a.b/c"), links("<https://a.b/c>"))
        assertEquals(listOf("https://a.b/c"), links("[text](https://a.b/c)more"))
        assertEquals(listOf("https://en.wikipedia.org/wiki/A_(b)"), links("(https://en.wikipedia.org/wiki/A_(b))"))
        assertEquals(emptyList<String>(), links("https:// nothing"))
    }

    @Test
    fun linksGetTheirEmbeds() {
        val found = read(
            MediaTab.LINKS,
            """"content":"https://youtu.be/1 and https://a.b/","embeds":[
                {"type":"video","title":"Song","url":"https://www.youtube.com/watch?v=1"},
                {"type":"link","title":"Page","url":"https://a.b"}]""",
        )
        assertEquals(listOf("https://youtu.be/1", "https://a.b/"), found.map { it.link })
        assertEquals(listOf("Song", "Page"), found.map { it.title })

        val plain = read(MediaTab.LINKS, """"content":"https://www.a.b/c/ https://d.e","embeds":[{"title":"One","url":"https://other"}]""")
        assertEquals(List(2) { "https://www.a.b/c/ https://d.e" }, plain.map { it.title })
        val hidden = read(MediaTab.LINKS, """"content":"look ||https://a.b/c||"""")
        assertEquals(listOf("https://a.b/c"), hidden.map { it.title })

        val bot = read(MediaTab.LINKS, """"content":"","embeds":[{"title":"One","url":"https://a.b"},{"url":"https://a.b"}]""")
        assertEquals(listOf("One"), bot.map { it.title })
    }

    @Test
    fun stillsKeepTheirShape() {
        assertEquals(
            "$proxy/a.png?ex=1&hm=2&width=200&height=100&format=webp",
            PictureLinks.filling("$proxy/a.png?ex=1&hm=2&width=9&", 2000, 1000, 100, 100),
        )
        // Never enlarged.
        assertEquals("$proxy/a.png?width=20&height=10&format=webp", PictureLinks.filling("$proxy/a.png", 20, 10, 100, 100))
        // A long strip.
        assertEquals("$proxy/a.png?width=4&height=400&format=webp", PictureLinks.filling("$proxy/a.png", 100, 10000, 100, 100))
        assertEquals("$proxy/a.png?format=webp", PictureLinks.filling("$proxy/a.png", 0, 0, 100, 100))
        assertEquals("https://a.b/c.png", PictureLinks.filling("https://a.b/c.png", 20, 10, 100, 100))
        assertEquals("$proxy/a.heic?format=webp", PictureLinks.drawable("$proxy/a.heic"))
        assertEquals("$proxy/a.gif", PictureLinks.drawable("$proxy/a.gif"))
    }
}
