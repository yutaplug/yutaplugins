package com.github.yutaplug.fixes.embedplayer

import org.json.JSONObject

/** A TikTok video's file, from its page. TikTok only gives the file with the cookies that page set. */
internal object TikTokStreams {
    fun resolve(link: ServiceLink): PlayableStream {
        var page = WebPage.load(if (link.kind == "video") "https://www.tiktok.com/@/video/${link.id}" else link.url)
        // TikTok's page now and then comes without the video in it, and has it the next time.
        var post = postIn(page.text)
        if (post == null) {
            page = WebPage.load(page.address)
            post = postIn(page.text)
        }
        if (post == null) throw CantPlay("TikTok didn't give this video")
        val headers = mapOf(
            "User-Agent" to WebPage.BROWSER,
            "Referer" to "https://www.tiktok.com/",
            "Cookie" to WebPage.join(page.cookies),
        )
        return read(post, headers) ?: throw CantPlay(if (post.has("imagePost")) "Photo posts open in TikTok" else "TikTok didn't give this video")
    }

    /** The post's own part of its page. */
    fun postIn(html: String): JSONObject? {
        val json = scriptIn(html, "__UNIVERSAL_DATA_FOR_REHYDRATION__") ?: return null
        val detail = JSONObject(json).optJSONObject("__DEFAULT_SCOPE__")?.optJSONObject("webapp.video-detail") ?: return null
        return detail.optJSONObject("itemInfo")?.optJSONObject("itemStruct")
    }

    fun read(post: JSONObject, headers: Map<String, String>): PlayableStream? {
        val video = post.optJSONObject("video") ?: return null
        val url = video.optString("playAddr")
        if (url.isEmpty()) return null
        val width = video.optInt("width")
        val height = video.optInt("height")
        val side = Math.min(width, height)
        return PlayableStream(
            post.optString("desc").takeIf { it.isNotEmpty() },
            versions = listOf(Version("${side}p", side, width, height, url, false)),
            headers = headers,
        )
    }

    /** What's in the page's script called [id]. */
    fun scriptIn(html: String, id: String): String? {
        val tag = html.indexOf("id=\"$id\"")
        if (tag < 0) return null
        val start = html.indexOf('>', tag) + 1
        val end = html.indexOf("</script>", start)
        return if (start > 0 && end > start) html.substring(start, end) else null
    }
}
