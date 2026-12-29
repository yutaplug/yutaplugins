package com.github.yutaplug.fixes.embedplayer

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sites' answers, cut down to the fields that are read. */
class StreamAnswersTest {
    private fun video(itag: Int, label: String, width: Int, height: Int, codec: String = "avc1.640028") =
        "{\"itag\":$itag,\"url\":\"https://v/$itag\",\"mimeType\":\"video/mp4; codecs=\\\"$codec\\\"\"," +
            "\"width\":$width,\"height\":$height,\"qualityLabel\":\"$label\"}"

    private val sound = "{\"itag\":140,\"url\":\"https://v/140\",\"mimeType\":\"audio/mp4; codecs=\\\"mp4a.40.2\\\"\",\"bitrate\":130000}"

    private fun youTube(formats: String, details: String = "\"title\":\"A video\"", more: String = "") =
        JSONObject("{\"playabilityStatus\":{\"status\":\"OK\"},\"videoDetails\":{$details},\"streamingData\":{$formats}$more}")

    @Test
    fun youTubeVideo() {
        val captions = ",\"captions\":{\"playerCaptionsTracklistRenderer\":{\"captionTracks\":[" +
            "{\"baseUrl\":\"https://c/en?a=1&fmt=srv3&b=2\",\"name\":{\"runs\":[{\"text\":\"English\"}]},\"languageCode\":\"en\"}," +
            "{\"baseUrl\":\"https://c/asr?a=1\",\"name\":{\"runs\":[{\"text\":\"English (auto-generated)\"}]},\"kind\":\"asr\"}]}}"
        val formats = "\"adaptiveFormats\":[${video(136, "720p", 1280, 720)},${video(299, "1080p60", 1920, 1080)}," +
            "${video(399, "1080p", 1920, 1080, "av01.0.08M.08")},${video(134, "360p", 640, 360)},$sound]"
        val stream = YouTubeStreams.read(youTube(formats, more = captions))!!
        assertEquals("A video", stream.title)
        assertEquals(listOf("1080p60", "720p", "360p"), stream.versions.map { it.label })
        assertEquals("https://v/299", stream.versions[0].url)
        assertEquals("https://v/140", stream.audio)
        assertEquals(listOf("English", "English (auto-generated)"), stream.captions.map { it.label })
        assertEquals("https://c/en?a=1&b=2&fmt=vtt", stream.captions[0].url)
        // The picked quality, or the next one down, or the lowest there is.
        assertEquals(1080, stream.versionFor(1080, 1080)!!.side)
        assertEquals(360, stream.versionFor(480, 1080)!!.side)
        assertEquals(360, stream.versionFor(144, 1080)!!.side)
        assertEquals(720, stream.versionFor(PlayableStream.AUTO, 720)!!.side)
        assertEquals(3, stream.downloads(true).size)
        assertEquals(0, stream.downloads(false).size)
    }

    /** A Spanish video asked for in English: the made-up English sound is the default one. */
    @Test
    fun youTubeDubbed() {
        fun track(url: String, id: String, default: Boolean, bitrate: Int, more: String = "") =
            "{\"itag\":140,\"url\":\"https://v/$url\",\"mimeType\":\"audio/mp4; codecs=\\\"mp4a.40.2\\\"\",\"bitrate\":$bitrate," +
                "\"audioTrack\":{\"displayName\":\"-\",\"id\":\"$id\",\"audioIsDefault\":$default}$more}"
        val sounds = listOf(
            track("dub", "en-US.10", true, 131000),
            track("even", "es-US.4", false, 132000, ",\"isDrc\":true"),
            track("own", "es-US.4", false, 130000),
            track("other", "ru.10", false, 133000),
        )
        val stream = YouTubeStreams.read(youTube("\"adaptiveFormats\":[${video(136, "720p", 1280, 720)},${sounds.joinToString(",")}]"))!!
        assertEquals("https://v/own", stream.audio)
    }

    /** The answer with whole files has no captions, so another one's are added. */
    @Test
    fun youTubeCaptionsFromAnotherAnswer() {
        val bare = YouTubeStreams.read(youTube("\"adaptiveFormats\":[${video(136, "720p", 1280, 720)},$sound]"))!!
        val stream = YouTubeStreams.withCaptions(bare, listOf(CaptionTrack("English", "https://c/en")))
        assertEquals(listOf("English"), stream.captions.map { it.label })
        assertEquals("A video", stream.title)
        assertEquals("https://v/136", stream.versions[0].url)
        assertEquals("https://v/140", stream.audio)
        assertTrue(stream.inPieces)
    }

    @Test
    fun youTubeShort() {
        val stream = YouTubeStreams.read(youTube("\"adaptiveFormats\":[${video(137, "1080p", 1080, 1920)},$sound]"))!!
        assertEquals(1080, stream.versions[0].side)
    }

    @Test
    fun youTubeWithoutLinksHasNothing() {
        assertNull(YouTubeStreams.read(youTube("\"adaptiveFormats\":[{\"itag\":137,\"mimeType\":\"video/mp4; codecs=\\\"avc1\\\"\"}]")))
        val refused = JSONObject("{\"playabilityStatus\":{\"status\":\"ERROR\",\"reason\":\"This video is unavailable\"}}")
        assertNull(YouTubeStreams.read(refused))
        assertEquals("This video is unavailable", YouTubeStreams.problemOf(refused))
        val signIn = JSONObject(
            "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"Sign in to confirm you’re not a bot\"}}",
        )
        assertTrue(YouTubeStreams.problemOf(signIn).endsWith("Try again in a moment"))
    }

    @Test
    fun youTubeWholeFile() {
        val stream = YouTubeStreams.read(youTube("\"formats\":[${video(18, "360p", 640, 360)}]"))!!
        assertFalse(stream.versions[0].silent)
        assertEquals(1, stream.downloads(false).size)
    }

    @Test
    fun youTubeLive() {
        val live = "\"title\":\"Now\",\"isLive\":true"
        assertNull(YouTubeStreams.read(youTube("\"adaptiveFormats\":[${video(136, "720p", 1280, 720)},$sound]", live)))
        val stream = YouTubeStreams.read(youTube("\"hlsManifestUrl\":\"https://v/live.m3u8\"", live))!!
        assertTrue(stream.live)
        assertEquals("https://v/live.m3u8", stream.hls)
        assertNull(stream.versionFor(PlayableStream.AUTO, 1080))
        assertEquals(720, stream.versionFor(720, 1080)!!.side)
        assertTrue(stream.downloads(true).isEmpty())
    }

    @Test
    fun twitchClip() {
        val data = JSONObject(
            "{\"clip\":{\"title\":\"Nice\",\"playbackAccessToken\":{\"signature\":\"ab\",\"value\":\"{\\\"a\\\":1}\"}," +
                "\"videoQualities\":[{\"quality\":\"720\",\"sourceURL\":\"https://t/720.mp4\"},{\"quality\":\"1080\",\"sourceURL\":\"https://t/1080.mp4\"}]}}",
        )
        val stream = TwitchStreams.readClip(data)!!
        assertEquals(listOf("1080p", "720p"), stream.versions.map { it.label })
        assertEquals("https://t/1080.mp4?sig=ab&token=%7B%22a%22%3A1%7D", stream.versions[0].url)
        assertNull(TwitchStreams.readClip(JSONObject("{\"clip\":null}")))
    }

    @Test
    fun twitchSizes() {
        val list = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=6000,RESOLUTION=1920x1080,CODECS=\"avc1\"\nhttps://a\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=200,CODECS=\"mp4a\"\nhttps://audio\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=600,RESOLUTION=640x360\nhttps://b\n"
        assertEquals(listOf("1080p", "360p"), TwitchStreams.sizesIn(list).map { it.label })
    }

    @Test
    fun tikTok() {
        val html = "<script id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\" type=\"application/json\">{\"__DEFAULT_SCOPE__\":{\"webapp.video-detail\":" +
            "{\"itemInfo\":{\"itemStruct\":{\"desc\":\"Hi\",\"video\":{\"playAddr\":\"https:\\u002F\\u002Fv\\u002Fa?b=1\\u0026c=2\",\"width\":576,\"height\":1024}}}}}}</script>"
        val stream = TikTokStreams.read(TikTokStreams.postIn(html)!!, mapOf("Referer" to "x"))!!
        assertEquals("https://v/a?b=1&c=2", stream.versions[0].url)
        assertEquals(576, stream.versions[0].side)
        assertNull(TikTokStreams.postIn("<html></html>"))
    }

    private fun spotify(entity: String) = JSONObject("{\"props\":{\"pageProps\":{\"state\":{\"data\":{\"entity\":$entity}}}}}")

    @Test
    fun spotify() {
        val track = SpotifyPreviews.read(spotify("{\"title\":\"Song\",\"artists\":[{\"name\":\"Someone\"}],\"audioPreview\":{\"url\":\"https://p/1\"}}"))!!
        assertEquals("Song – Someone", track.stream!!.title)
        assertTrue(track.stream!!.preview)
        // Songs without a preview are left out.
        val album = SpotifyPreviews.read(
            spotify("{\"trackList\":[{\"title\":\"One\",\"subtitle\":\"A\",\"audioPreview\":{\"url\":\"https://p/1\"}},{\"title\":\"Two\",\"subtitle\":\"A\"}]}"),
        )!!
        assertEquals(1, album.songs.size)
        assertEquals("https://p/1", album.songs[0].load().audio)
        assertNull(SpotifyPreviews.read(spotify("{\"title\":\"Song\"}")))
    }

    private fun transcoding(url: String, protocol: String, type: String) =
        "{\"url\":\"$url\",\"snipped\":false,\"format\":{\"protocol\":\"$protocol\",\"mime_type\":\"$type\"}}"

    @Test
    fun soundCloud() {
        val encrypted = transcoding("e", "cbc-encrypted-hls", "audio/mp4; codecs=\\\"mp4a\\\"")
        val opus = transcoding("o", "hls", "audio/ogg; codecs=\\\"opus\\\"")
        val aac = transcoding("a", "hls", "audio/mp4; codecs=\\\"mp4a.40.2\\\"")
        val track = JSONObject("{\"media\":{\"transcodings\":[$encrypted,$opus,$aac]}}")
        assertEquals("a", SoundCloudStreams.choose(track)!!.optString("url"))
        assertNull(SoundCloudStreams.choose(JSONObject("{\"media\":{\"transcodings\":[$encrypted]}}")))
        val key = "abcdefghijklmnopqrstuvwxyz012345"
        assertEquals(key, SoundCloudStreams.keyIn("x({client_id:\"$key\",a:1})"))
        assertEquals(key, SoundCloudStreams.keyIn("{\"hydratable\":\"apiClient\",\"data\":{\"id\":\"$key\"}}"))
        val asked = ArrayList<Long>()
        val songs = SoundCloudStreams.songsOf(JSONArray("[{\"id\":1,\"title\":\"T\",\"media\":{}},{\"id\":2}]")) {
            asked.add(it)
            JSONObject()
        }
        assertEquals(listOf("T", ""), songs.map { it.title })
        assertTrue(asked.isEmpty())
    }
}
