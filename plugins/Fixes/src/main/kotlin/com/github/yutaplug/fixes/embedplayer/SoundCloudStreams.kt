package com.github.yutaplug.fixes.embedplayer

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.regex.Pattern

/** SoundCloud tracks and sets, through the API its website uses, with the public key that website has in its scripts. */
internal object SoundCloudStreams {
    @Volatile private var key: String? = null

    fun resolve(link: ServiceLink): Resolved {
        // A short link leads to the real one.
        val address = if (link.kind == "short") WebPage.load(link.url).address.substringBefore('?') else link.url
        val item = JSONObject(api("resolve?url=${URLEncoder.encode(address, "UTF-8")}"))
        if (item.optString("kind") == "track") return Resolved(streamOf(item))
        val tracks = item.optJSONArray("tracks") ?: throw CantPlay("SoundCloud didn't give this track")
        val songs = songsOf(tracks) { id -> JSONObject(api("tracks/$id")) }
        if (songs.isEmpty()) throw CantPlay("This set is empty")
        return Resolved(null, songs)
    }

    /** A set only comes with its first tracks whole; the rest have just their id, and are loaded in their turn. */
    fun songsOf(tracks: JSONArray, load: (Long) -> JSONObject): List<Song> {
        val songs = ArrayList<Song>()
        var index = 0
        while (index < tracks.length()) {
            val track = tracks.optJSONObject(index++) ?: continue
            val whole = track.has("media")
            songs.add(Song(if (whole) titleOf(track) else "") { streamOf(if (whole) track else load(track.optLong("id"))) })
        }
        return songs
    }

    private fun streamOf(track: JSONObject): PlayableStream {
        val chosen = choose(track) ?: throw CantPlay("This track can't be played here")
        val access = track.optString("track_authorization")
        val found = JSONObject(ask("${chosen.optString("url")}?track_authorization=${URLEncoder.encode(access, "UTF-8")}")).optString("url")
        if (found.isEmpty()) throw CantPlay("SoundCloud didn't give this track")
        val whole = chosen.optJSONObject("format")?.optString("protocol") == "progressive"
        return PlayableStream(
            titleOf(track),
            hls = if (whole) null else found,
            audio = if (whole) found else null,
            preview = chosen.optBoolean("snipped"),
        )
    }

    /** The stream to play: a plain file if there's one, or the best HLS one that isn't encrypted. */
    fun choose(track: JSONObject): JSONObject? {
        val all = track.optJSONObject("media")?.optJSONArray("transcodings") ?: return null
        var best: JSONObject? = null
        var bestScore = 0
        var index = 0
        while (index < all.length()) {
            val each = all.optJSONObject(index++) ?: continue
            val format = each.optJSONObject("format") ?: continue
            val type = format.optString("mime_type")
            val score = when (format.optString("protocol")) {
                "progressive" -> 4
                "hls" -> if (type.startsWith("audio/mp4")) 3 else if (type.startsWith("audio/mpeg;") || type == "audio/mpeg") 2 else 1
                else -> 0
            }
            if (score > bestScore) {
                best = each
                bestScore = score
            }
        }
        return best
    }

    private fun titleOf(track: JSONObject): String {
        val artist = track.optJSONObject("user")?.optString("username") ?: ""
        val title = track.optString("title")
        return if (artist.isEmpty()) title else "$title – $artist"
    }

    private fun api(path: String) = ask("https://api-v2.soundcloud.com/$path")

    private fun ask(address: String): String {
        val known = key
        val page = WebPage.load(withKey(address, known ?: findKey()))
        if (page.ok) return page.text
        // The key changes now and then.
        if (known != null && (page.status == 401 || page.status == 403)) {
            val again = WebPage.load(withKey(address, findKey()))
            if (again.ok) return again.text
        }
        throw CantPlay(if (page.status == 404) "This track isn't available" else "SoundCloud didn't answer (${page.status})")
    }

    private fun withKey(address: String, id: String) = address + (if (address.contains('?')) "&" else "?") + "client_id=$id"

    private fun findKey(): String {
        val home = WebPage.load("https://soundcloud.com/discover").text
        val scripts = ArrayList<String>()
        val found = SCRIPT.matcher(home)
        while (found.find()) scripts.add(found.group(1)!!)
        // It's in one of the last ones.
        var index = scripts.size - 1
        while (index >= 0) {
            val id = keyIn(WebPage.load(scripts[index--]).text) ?: continue
            key = id
            return id
        }
        val inPage = keyIn(home) ?: throw CantPlay("SoundCloud changed, so this can't be played here right now")
        key = inPage
        return inPage
    }

    fun keyIn(text: String): String? {
        val found = KEY.matcher(text)
        return if (found.find()) found.group(1) else null
    }

    private val SCRIPT = Pattern.compile("src=\"(https://a-v2\\.sndcdn\\.com/assets/[^\"]+\\.js)\"")
    private val KEY = Pattern.compile("(?:client_id[=:]\"?|\"hydratable\":\"apiClient\",\"data\":\\{\"id\":\")([A-Za-z0-9]{32})")
}
