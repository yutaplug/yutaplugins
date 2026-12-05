package com.github.yutaplug.fixes.frecents

import com.aliucord.api.SettingsAPI
import com.discord.stores.StoreStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Favorite pictures and videos ("Favorite any media"), shown in the picker's Media tab. Discord has nothing like it,
 * so they're kept on this phone only, per account, newest first, in Fixes' settings (`favoriteMedia_<user id>`): a
 * JSON list of links, files and sizes. At most [LIMIT]; the oldest go first.
 */
internal object MediaFavorites {
    private const val LIMIT = 500

    @Volatile private var settings: SettingsAPI? = null

    /** The list read for [loadedFor], so it's parsed once per account, not on every draw. */
    private var loaded: ArrayList<FavoriteGif>? = null
    private var loadedFor = ""

    /** Bumped on each change, so an open Media tab knows to redraw. */
    @Volatile var version = 0L
        private set

    fun start(settings: SettingsAPI) {
        this.settings = settings
    }

    fun stop() {
        synchronized(this) {
            settings = null
            loaded = null
            loadedFor = ""
        }
    }

    /** The favorites, newest first (a copy). */
    fun list(): List<FavoriteGif> = synchronized(this) { ArrayList(current() ?: return emptyList()) }

    fun contains(media: FavoriteGif): Boolean = synchronized(this) { find(current() ?: return false, media) >= 0 }

    /** Adds [media] at the top, or removes it. False when there's no account or settings to save to. */
    fun set(media: FavoriteGif, favorite: Boolean): Boolean {
        synchronized(this) {
            val list = current() ?: return false
            val at = find(list, media)
            if (at >= 0) list.removeAt(at)
            if (favorite) {
                list.add(0, FavoriteGif(media.url, media.src, media.video, media.width, media.height, System.currentTimeMillis()))
                while (list.size > LIMIT) list.removeAt(list.size - 1)
            }
            save(list)
            version++
        }
        return true
    }

    private fun find(list: List<FavoriteGif>, media: FavoriteGif): Int {
        var i = 0
        while (i < list.size) {
            if (GifMedia.sameGif(list[i].url, list[i].src, media)) return i
            i++
        }
        return -1
    }

    private fun key(): String? {
        val id = StoreStream.getUsers().me?.id ?: return null
        return "favoriteMedia_$id"
    }

    /** The open account's list, read the first time it's asked for. Null without an account or settings. */
    private fun current(): ArrayList<FavoriteGif>? {
        val store = settings ?: return null
        val key = key() ?: return null
        loaded?.let { if (loadedFor == key) return it }
        val list = ArrayList<FavoriteGif>()
        try {
            val array = JSONArray(store.getString(key, "[]"))
            var i = 0
            while (i < array.length()) {
                val each = array.optJSONObject(i++) ?: continue
                val url = each.optString("url")
                if (url.isEmpty()) continue
                list.add(
                    FavoriteGif(
                        url,
                        each.optString("src", url),
                        each.optBoolean("video"),
                        each.optInt("width"),
                        each.optInt("height"),
                        each.optLong("added"),
                    ),
                )
            }
        } catch (_: Exception) {
            // A list that can't be read starts over rather than breaking the tab.
        }
        loaded = list
        loadedFor = key
        return list
    }

    private fun save(list: List<FavoriteGif>) {
        val store = settings ?: return
        val array = JSONArray()
        for (media in list) {
            array.put(
                JSONObject()
                    .put("url", media.url)
                    .put("src", media.src)
                    .put("video", media.video)
                    .put("width", media.width)
                    .put("height", media.height)
                    .put("added", media.order),
            )
        }
        store.setString(loadedFor, array.toString())
    }
}
