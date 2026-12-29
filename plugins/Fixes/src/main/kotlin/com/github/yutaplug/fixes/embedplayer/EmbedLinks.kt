package com.github.yutaplug.fixes.embedplayer

import java.util.regex.Pattern

/** The sites whose embeds play in the chat. */
internal enum class Service(val title: String, val audio: Boolean) {
    YOUTUBE("YouTube", false),
    TWITCH("Twitch", false),
    TIKTOK("TikTok", false),
    SOUNDCLOUD("SoundCloud", true),
    SPOTIFY("Spotify", true),
}

/**
 * Something to play on a site. [kind] tells apart what one site has (a Twitch clip, video or channel, a Spotify track
 * or album), [id] is its name there, and [url] the page to open when it can't be played.
 */
internal class ServiceLink(val service: Service, val kind: String, val id: String, val url: String, val startMs: Long = 0L)

/** Finds what an embed's link plays. Links these sites have for anything else (profiles, searches) give null. */
internal object EmbedLinks {
    fun find(url: String?): ServiceLink? {
        if (url == null) return null
        val parts = ADDRESS.matcher(url)
        if (!parts.find()) return null
        val host = parts.group(1)!!.lowercase().removePrefix("www.").removePrefix("m.")
        val path = parts.group(2) ?: ""
        val query = parts.group(3) ?: ""
        return when (host) {
            "youtube.com", "music.youtube.com", "youtube-nocookie.com" -> youTube(path, query, url)
            "youtu.be" -> first(YOUTUBE_SHORT, path)?.let { ServiceLink(Service.YOUTUBE, "video", it, url, startOf(query)) }
            "twitch.tv" -> twitch(path, query, url)
            "clips.twitch.tv" -> {
                val clip = first(TWITCH_SLUG, "/" + (parameter(query, "clip") ?: "")) ?: first(TWITCH_SLUG, path)
                clip?.takeIf { it != "embed" }?.let { ServiceLink(Service.TWITCH, "clip", it, url) }
            }
            "player.twitch.tv" -> twitchPlayer(query, url)
            "tiktok.com" -> {
                val id = first(TIKTOK_VIDEO, path)
                if (id != null) {
                    ServiceLink(Service.TIKTOK, "video", id, url)
                } else {
                    first(TIKTOK_SHARED, path)?.let { ServiceLink(Service.TIKTOK, "short", it, url) }
                }
            }
            "vm.tiktok.com", "vt.tiktok.com" -> first(TIKTOK_SHORT, path)?.let { ServiceLink(Service.TIKTOK, "short", it, url) }
            "soundcloud.com" -> soundCloud(path, url)
            "on.soundcloud.com" -> first(SOUNDCLOUD_SHORT, path)?.let { ServiceLink(Service.SOUNDCLOUD, "short", it, url) }
            "open.spotify.com" -> {
                val found = SPOTIFY.matcher(path)
                if (found.find()) ServiceLink(Service.SPOTIFY, found.group(1)!!, found.group(2)!!, url) else null
            }
            else -> null
        }
    }

    private fun youTube(path: String, query: String, url: String): ServiceLink? {
        val id = if (path == "/watch") parameter(query, "v")?.takeIf { YOUTUBE_ID.matcher(it).matches() } else first(YOUTUBE_PATH, path)
        return id?.let { ServiceLink(Service.YOUTUBE, "video", it, url, startOf(query)) }
    }

    private fun twitch(path: String, query: String, url: String): ServiceLink? {
        first(TWITCH_VIDEO, path)?.let { return ServiceLink(Service.TWITCH, "video", it, url, startOf(query)) }
        first(TWITCH_CLIP, path)?.let { return ServiceLink(Service.TWITCH, "clip", it, url) }
        val channel = first(TWITCH_CHANNEL, path)?.lowercase() ?: return null
        return if (channel in TWITCH_PAGES) null else ServiceLink(Service.TWITCH, "channel", channel, url)
    }

    private fun twitchPlayer(query: String, url: String): ServiceLink? {
        first(TWITCH_VIDEO_ID, parameter(query, "video") ?: "")?.let { video ->
            return ServiceLink(Service.TWITCH, "video", video, "https://www.twitch.tv/videos/$video", startOf(query))
        }
        return first(TWITCH_CHANNEL, "/" + (parameter(query, "channel") ?: ""))?.let { ServiceLink(Service.TWITCH, "channel", it.lowercase(), url) }
    }

    private fun soundCloud(path: String, url: String): ServiceLink? {
        val found = SOUNDCLOUD.matcher(path)
        if (!found.find()) return null
        val user = found.group(1)!!
        val item = found.group(2)!!
        if (user in SOUNDCLOUD_PAGES || item in SOUNDCLOUD_TABS) return null
        // "/sets" without a name is the person's list of sets.
        if (item == "sets" && found.group(3) == null) return null
        return ServiceLink(Service.SOUNDCLOUD, if (item == "sets") "set" else "track", path.trim('/'), url)
    }

    /** Where to start, from `t=90`, `t=90s`, `t=1h2m3s` or `start=90`. */
    fun startOf(query: String): Long {
        val value = parameter(query, "t") ?: parameter(query, "start") ?: return 0L
        val time = TIME.matcher(value)
        if (!time.matches()) return 0L
        val hours = time.group(1)?.toLongOrNull() ?: 0L
        val minutes = time.group(2)?.toLongOrNull() ?: 0L
        val seconds = time.group(3)?.toLongOrNull() ?: 0L
        return (hours * 3600 + minutes * 60 + seconds) * 1000
    }

    private fun parameter(query: String, name: String): String? {
        for (part in query.split('&')) {
            if (part.startsWith("$name=")) return part.substring(name.length + 1).takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun first(pattern: Pattern, text: String): String? {
        val found = pattern.matcher(text)
        return if (found.find()) found.group(1) else null
    }

    private val ADDRESS = Pattern.compile("^https?://([^/?#:]+)(?::\\d+)?([^?#]*)(?:\\?([^#]*))?")
    private val YOUTUBE_ID = Pattern.compile("[A-Za-z0-9_-]{11}")
    private val YOUTUBE_SHORT = Pattern.compile("^/([A-Za-z0-9_-]{11})/?$")
    private val YOUTUBE_PATH = Pattern.compile("^/(?:shorts|live|embed|v)/([A-Za-z0-9_-]{11})/?$")
    private val TWITCH_SLUG = Pattern.compile("^/([A-Za-z0-9_-]+)/?$")
    private val TWITCH_VIDEO = Pattern.compile("^/(?:[A-Za-z0-9_]+/)?(?:videos|v)/(\\d+)/?$")
    private val TWITCH_VIDEO_ID = Pattern.compile("^v?(\\d+)$")
    private val TWITCH_CLIP = Pattern.compile("^/[A-Za-z0-9_]+/clip/([A-Za-z0-9_-]+)/?$")
    private val TWITCH_CHANNEL = Pattern.compile("^/([A-Za-z0-9_]{2,25})/?$")
    private val TWITCH_PAGES = setOf("directory", "downloads", "jobs", "search", "settings", "store", "subscriptions", "wallet", "drops", "turbo", "login", "signup")
    private val TIKTOK_VIDEO = Pattern.compile("^/(?:@[^/]*/video|embed/v2|embed|player/v1|v)/(\\d+)")
    private val TIKTOK_SHARED = Pattern.compile("^/t/([A-Za-z0-9]+)/?$")
    private val TIKTOK_SHORT = Pattern.compile("^/([A-Za-z0-9]+)/?$")
    private val SOUNDCLOUD = Pattern.compile("^/([A-Za-z0-9_-]+)/([A-Za-z0-9_-]+)(?:/([A-Za-z0-9_-]+))?(?:/[A-Za-z0-9_-]+)?/?$")
    private val SOUNDCLOUD_SHORT = Pattern.compile("^/([A-Za-z0-9]+)/?$")
    private val SOUNDCLOUD_PAGES = setOf("discover", "stream", "you", "search", "upload", "pages", "charts", "settings", "messages", "tags", "stations")
    private val SOUNDCLOUD_TABS = setOf("tracks", "albums", "popular-tracks", "reposts", "likes", "followers", "following", "comments", "spotlight")
    private val SPOTIFY = Pattern.compile("^/(?:intl-[a-z-]+/)?(?:embed/)?(track|album|playlist|episode|show|artist)/([A-Za-z0-9]+)/?$")
    private val TIME = Pattern.compile("(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?")
}
