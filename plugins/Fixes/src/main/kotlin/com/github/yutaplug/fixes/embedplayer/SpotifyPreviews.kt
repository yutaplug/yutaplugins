package com.github.yutaplug.fixes.embedplayer

import org.json.JSONObject

/**
 * Spotify's 30-second previews, from the page it makes for embeds. Whole songs are encrypted and need a Spotify login,
 * so they can't be played here.
 */
internal object SpotifyPreviews {
    fun resolve(link: ServiceLink): Resolved {
        val page = WebPage.load("https://open.spotify.com/embed/${link.kind}/${link.id}")
        if (!page.ok) throw CantPlay("Spotify didn't answer (${page.status})")
        val json = TikTokStreams.scriptIn(page.text, "__NEXT_DATA__") ?: throw CantPlay("Spotify didn't give this")
        return read(JSONObject(json)) ?: throw CantPlay("Spotify has no preview of this")
    }

    fun read(data: JSONObject): Resolved? {
        val entity = data.optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")
            ?.optJSONObject("data")?.optJSONObject("entity") ?: return null
        val list = entity.optJSONArray("trackList")
        if (list != null && list.length() > 0) {
            val songs = ArrayList<Song>()
            var index = 0
            while (index < list.length()) {
                val track = list.optJSONObject(index++) ?: continue
                val stream = previewOf(track, track.optString("title"), track.optString("subtitle")) ?: continue
                songs.add(Song(stream.title ?: "") { stream })
            }
            return if (songs.isEmpty()) null else Resolved(null, songs)
        }
        val artist = entity.optJSONArray("artists")?.optJSONObject(0)?.optString("name") ?: ""
        return previewOf(entity, entity.optString("title"), artist)?.let { Resolved(it) }
    }

    private fun previewOf(track: JSONObject, title: String, artist: String): PlayableStream? {
        val url = track.optJSONObject("audioPreview")?.optString("url") ?: return null
        if (url.isEmpty()) return null
        return PlayableStream(if (artist.isEmpty()) title else "$title – $artist", audio = url, preview = true)
    }
}
