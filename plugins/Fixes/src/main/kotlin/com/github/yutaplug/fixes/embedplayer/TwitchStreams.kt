package com.github.yutaplug.fixes.embedplayer

import org.json.JSONObject
import java.net.URLEncoder
import java.util.regex.Pattern

/** Twitch clips (files), and past and live streams (HLS), with the short-lived tokens Twitch's own site asks for. */
internal object TwitchStreams {
    fun resolve(link: ServiceLink): PlayableStream = when (link.kind) {
        "clip" -> clip(link.id)
        "video" -> video(link.id)
        else -> channel(link.id)
    }

    private fun clip(slug: String): PlayableStream {
        val data = ask("clip(slug:\"$slug\"){title playbackAccessToken(params:$PARAMETERS){signature value} videoQualities{quality sourceURL}}")
        return readClip(data) ?: throw CantPlay("This clip isn't available")
    }

    fun readClip(data: JSONObject): PlayableStream? {
        val clip = data.optJSONObject("clip") ?: return null
        val token = clip.optJSONObject("playbackAccessToken") ?: return null
        val access = "?sig=${encode(token.optString("signature"))}&token=${encode(token.optString("value"))}"
        val qualities = clip.optJSONArray("videoQualities") ?: return null
        val versions = LinkedHashMap<Int, Version>()
        var index = 0
        while (index < qualities.length()) {
            val each = qualities.optJSONObject(index++) ?: continue
            val side = each.optString("quality").toIntOrNull() ?: continue
            val url = each.optString("sourceURL")
            if (url.isEmpty() || versions.containsKey(side)) continue
            versions[side] = Version("${side}p", side, 0, 0, url + access, false)
        }
        if (versions.isEmpty()) return null
        return PlayableStream(clip.optString("title"), versions = versions.values.sortedByDescending { it.side })
    }

    private fun video(id: String): PlayableStream {
        val data = ask("videoPlaybackAccessToken(id:\"$id\",params:$PARAMETERS){signature value} video(id:\"$id\"){title}")
        val token = data.optJSONObject("videoPlaybackAccessToken") ?: throw CantPlay("This video isn't available")
        return stream("https://usher.ttvnw.net/vod/$id.m3u8", token, data.optJSONObject("video")?.optString("title"), false)
    }

    private fun channel(name: String): PlayableStream {
        val data = ask("streamPlaybackAccessToken(channelName:\"$name\",params:$PARAMETERS){signature value} user(login:\"$name\"){stream{title}}")
        val user = data.optJSONObject("user") ?: throw CantPlay("This channel isn't available")
        val live = user.optJSONObject("stream") ?: throw CantPlay("This channel isn't live right now")
        val token = data.optJSONObject("streamPlaybackAccessToken") ?: throw CantPlay("This channel isn't available")
        return stream("https://usher.ttvnw.net/api/channel/hls/$name.m3u8", token, live.optString("title"), true)
    }

    private fun stream(address: String, token: JSONObject, title: String?, live: Boolean): PlayableStream {
        val url = "$address?allow_source=true&sig=${encode(token.optString("signature"))}&token=${encode(token.optString("value"))}"
        val list = WebPage.load(url)
        // Twitch refuses the list itself for videos only subscribers may see.
        if (!list.ok) throw CantPlay(if (live) "This channel isn't live right now" else "This video is only for subscribers, or was deleted")
        return PlayableStream(title, hls = url, versions = sizesIn(list.text), live = live)
    }

    /** The qualities an HLS list has, best first. */
    fun sizesIn(list: String): List<Version> {
        val found = LinkedHashMap<Int, Version>()
        val sizes = SIZE.matcher(list)
        while (sizes.find()) {
            val width = sizes.group(1)!!.toInt()
            val height = sizes.group(2)!!.toInt()
            val side = Math.min(width, height)
            if (!found.containsKey(side)) found[side] = Version("${side}p", side, width, height, null, false)
        }
        return found.values.sortedByDescending { it.side }
    }

    private fun ask(query: String): JSONObject {
        val body = JSONObject().put("query", "query{$query}").toString()
        val page = WebPage.load("https://gql.twitch.tv/gql", mapOf("Client-Id" to SITE, "Content-Type" to "application/json"), body)
        if (!page.ok) throw CantPlay("Twitch didn't answer (${page.status})")
        return JSONObject(page.text).optJSONObject("data") ?: throw CantPlay("Twitch didn't give this video")
    }

    private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

    /** The public id of Twitch's own website. */
    private const val SITE = "kimne78kx3ncx6brgo4mv6wki5h1ko"
    private const val PARAMETERS = "{platform:\"web\",playerBackend:\"mediaplayer\",playerType:\"embed\"}"
    private val SIZE = Pattern.compile("#EXT-X-STREAM-INF:[^\\n]*RESOLUTION=(\\d+)x(\\d+)")
}
