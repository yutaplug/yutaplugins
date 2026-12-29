package com.github.yutaplug.fixes.embedplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmbedLinksTest {
    private fun check(url: String, service: Service, kind: String, id: String, startMs: Long = 0L) {
        val link = EmbedLinks.find(url) ?: throw AssertionError("Nothing found in $url")
        assertEquals(url, service, link.service)
        assertEquals(url, kind, link.kind)
        assertEquals(url, id, link.id)
        assertEquals(url, startMs, link.startMs)
    }

    @Test
    fun youTube() {
        for (url in listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://m.youtube.com/watch?app=desktop&v=dQw4w9WgXcQ&feature=share",
            "https://youtu.be/dQw4w9WgXcQ?si=abc",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://youtube.com/live/dQw4w9WgXcQ",
            "https://www.youtube.com/embed/dQw4w9WgXcQ",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
        )) check(url, Service.YOUTUBE, "video", "dQw4w9WgXcQ")
        check("https://youtu.be/dQw4w9WgXcQ?t=90", Service.YOUTUBE, "video", "dQw4w9WgXcQ", 90_000)
        check("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1h2m3s", Service.YOUTUBE, "video", "dQw4w9WgXcQ", 3_723_000)
        check("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=never", Service.YOUTUBE, "video", "dQw4w9WgXcQ")
    }

    @Test
    fun twitch() {
        check("https://www.twitch.tv/SomeOne", Service.TWITCH, "channel", "someone")
        check("https://www.twitch.tv/videos/123456?t=0h1m5s", Service.TWITCH, "video", "123456", 65_000)
        check("https://clips.twitch.tv/Brave-Clip_1", Service.TWITCH, "clip", "Brave-Clip_1")
        check("https://clips.twitch.tv/embed?clip=Brave-Clip_1&parent=x", Service.TWITCH, "clip", "Brave-Clip_1")
        check("https://www.twitch.tv/someone/clip/Brave-Clip_1", Service.TWITCH, "clip", "Brave-Clip_1")
        check("https://player.twitch.tv/?channel=someone&parent=x", Service.TWITCH, "channel", "someone")
        check("https://player.twitch.tv/?video=v99&parent=x", Service.TWITCH, "video", "99")
        // Anything else is never put in a request.
        assertNull(EmbedLinks.find("https://player.twitch.tv/?channel=a\"){id}"))
    }

    @Test
    fun tikTok() {
        check("https://www.tiktok.com/@some.one/video/6718335390845095173?is=1", Service.TIKTOK, "video", "6718335390845095173")
        check("https://vm.tiktok.com/ZMabc123/", Service.TIKTOK, "short", "ZMabc123")
        check("https://www.tiktok.com/t/ZTabc123/", Service.TIKTOK, "short", "ZTabc123")
    }

    @Test
    fun songs() {
        check("https://soundcloud.com/forss/flickermood", Service.SOUNDCLOUD, "track", "forss/flickermood")
        check("https://soundcloud.com/forss/sets/soulhack", Service.SOUNDCLOUD, "set", "forss/sets/soulhack")
        check("https://on.soundcloud.com/AbC123", Service.SOUNDCLOUD, "short", "AbC123")
        check("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=x", Service.SPOTIFY, "track", "4uLU6hMCjMI75M1A2tKUQC")
        check("https://open.spotify.com/intl-es/album/6N9PS4QXF1D0OWPk0Sxtb4", Service.SPOTIFY, "album", "6N9PS4QXF1D0OWPk0Sxtb4")
    }

    @Test
    fun otherPagesAreLeftAlone() {
        for (url in listOf(
            null,
            "not a link",
            "https://www.youtube.com/@YouTube",
            "https://www.youtube.com/playlist?list=PL123",
            "https://www.twitch.tv/directory",
            "https://www.tiktok.com/@some.one",
            "https://soundcloud.com/forss",
            "https://soundcloud.com/forss/likes",
            "https://soundcloud.com/forss/sets",
            "https://open.spotify.com/user/someone",
            "https://fxtwitter.com/someone/status/1",
            "https://notyoutube.com/watch?v=dQw4w9WgXcQ",
        )) assertNull(url, EmbedLinks.find(url))
    }
}
