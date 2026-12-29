package com.github.yutaplug.fixes.frecents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GifMediaTest {
    private val tenorMp4 = "https://media.tenor.com/5XGmCH0FGOcAAAPo/anime-baka.mp4"
    private val proxied = "https://images-ext-1.discordapp.net/external/Ab3_dE-fG4hIjK/https/media.tenor.com/5XGmCH0FGOcAAAPo/anime-baka.mp4"

    @Test
    fun unwrapsTheMediaProxy() {
        assertEquals(tenorMp4, GifMedia.unproxied(proxied))
        assertEquals(tenorMp4, GifMedia.unproxied(proxied.replace("images-ext-1", "images-ext-2")))
        assertEquals(tenorMp4, GifMedia.unproxied(proxied.replace("images-ext-1.discordapp.net", "media.discordapp.net")))
    }

    @Test
    fun leavesOtherLinksAlone() {
        assertEquals(tenorMp4, GifMedia.unproxied(tenorMp4))
        val trick = "https://example.com/a.discordapp.net/external/sig/https/x.com/y.gif"
        assertEquals(trick, GifMedia.unproxied(trick))
    }

    @Test
    fun previewsAProxiedFavoriteFromTenorItself() {
        val starredHere = FavoriteGif("https://tenor.com/view/anime-baka-gif-123", proxied, true, 498, 280, 1)
        val starredOnWeb = FavoriteGif("https://tenor.com/view/anime-baka-gif-123", tenorMp4, true, 498, 280, 1)
        val expected = "https://media.tenor.com/5XGmCH0FGOcAAAAM/anime-baka.gif"
        assertEquals(expected, GifMedia.previewOf(starredOnWeb))
        assertEquals(expected, GifMedia.previewOf(starredHere))
    }

    @Test
    fun savesAPickerGifLikeNewerClients() {
        val page = "https://tenor.com/view/anime-baka-gif-123"
        val gif = GifMedia.fromPicker(page, "https://media.tenor.com/5XGmCH0FGOcAAAAM/anime-baka.gif", 220, 124)
        assertEquals(page, gif.url)
        assertEquals(tenorMp4, gif.src)
        assertTrue(gif.video)
        assertEquals("https://media.tenor.com/5XGmCH0FGOcAAAAM/anime-baka.gif", GifMedia.previewOf(gif))
        val other = GifMedia.fromPicker("", "https://example.com/cat.gif", 10, 10)
        assertEquals("https://example.com/cat.gif", other.url)
        assertFalse(other.video)
    }

    @Test
    fun neverGuessesAKlipyPicture() {
        // Klipy answers any made-up name with a "no longer available" picture, so its video is left as it is (the
        // picker then shows a still of it).
        val file = "https://static.klipy.com/ii/a8ada81afc59159ea5c8927feffa2e31/58/37/FU69y6annGX3nOB.mp4"
        val viewer = "https://images-ext-1.discordapp.net/external/YAOdZ857o_-9rYOzwmCpZ82bSpLKvooulkG79rEKuu4/https/static.klipy.com/ii/a8ada81afc59159ea5c8927feffa2e31/58/37/FU69y6annGX3nOB.mp4"
        assertEquals(file, GifMedia.previewOf(FavoriteGif("https://klipy.com/gifs/yuruyuri-akarin", file, true, 498, 470, 1)))
        assertFalse(GifMedia.isPicture(GifMedia.previewOf(FavoriteGif("https://klipy.com/gifs/yuruyuri-akarin", viewer, true, 498, 470, 1))))
    }

    @Test
    fun showsFavoritesAtTileSize() {
        val tiny = "https://media.tenor.com/5XGmCH0FGOcAAAAM/anime-baka.gif"
        assertEquals(tiny, GifMedia.tileVersion("https://media.tenor.com/5XGmCH0FGOcAAAAC/anime-baka.gif", 498, 280))
        assertEquals(tiny, GifMedia.tileVersion(tiny, 498, 280))
        assertEquals("https://media.giphy.com/media/abc123/200w.gif", GifMedia.tileVersion("https://media.giphy.com/media/abc123/giphy.gif", 0, 0))
        assertEquals(
            "https://media.discordapp.net/attachments/1/2/cat.gif?ex=1&is=2&hm=3&width=240&height=120",
            GifMedia.tileVersion("https://cdn.discordapp.com/attachments/1/2/cat.gif?ex=1&is=2&hm=3&", 800, 400),
        )
        val external = "https://images-ext-1.discordapp.net/external/sig/https/example.com/cat"
        assertEquals("$external.gif?width=240&height=480", GifMedia.tileVersion("$external.gif?width=900&height=900", 0, 0))
        assertEquals("$external.webp?width=240&height=240&animated=true", GifMedia.tileVersion("$external.webp", 900, 900))
        // A very tall one keeps its shape, as the proxy would crop it.
        assertEquals("$external.gif?width=120&height=960", GifMedia.tileVersion("$external.gif", 300, 2400))
        val still = GifMedia.tileVersion("$external.mp4", 100, 100)
        assertEquals("$external.mp4?width=240&height=240&format=webp", still)
        assertFalse(GifMedia.needsStill(still))
        // Small enough already, or on a host that has no smaller one.
        assertEquals("$external.gif", GifMedia.tileVersion("$external.gif", 200, 200))
        assertEquals("https://example.com/cat.gif?b=1", GifMedia.tileVersion("https://example.com/cat.gif?b=1", 900, 900))
        assertTrue(GifMedia.needsStill("https://static.klipy.com/ii/a/b.mp4"))
    }

    @Test
    fun sameGifUnderOtherLinks() {
        val saved = FavoriteGif("https://cdn.discordapp.com/attachments/1/2/cat.gif?ex=1&is=2&hm=3", "x", false, 0, 0, 0)
        assertTrue(GifMedia.sameGif(saved.url, saved.src, FavoriteGif("https://media.discordapp.net/attachments/1/2/cat.gif?ex=9", "y", false, 0, 0, 0)))
        assertFalse(GifMedia.sameGif(saved.url, saved.src, FavoriteGif("https://cdn.discordapp.com/attachments/1/2/dog.gif", "z", false, 0, 0, 0)))
        assertTrue(GifMedia.sameGif("https://tenor.com/view/a-gif-1", proxied, FavoriteGif("https://tenor.com/view/other-1", tenorMp4, true, 0, 0, 0)))
    }
}
