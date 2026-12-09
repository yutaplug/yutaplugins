package com.github.yutaplug.fixes.frecents

import com.aliucord.api.SettingsAPI
import com.discord.stores.StoreStream
import org.json.JSONArray

/**
 * Moves the pictures and videos that 1.2.9 to 1.2.14 kept on this phone ("Favorite any media", `favoriteMedia_<user
 * id>` in Fixes' settings) into your account's favorite GIFs, where Discord keeps them: its favorite GIFs list holds
 * pictures and videos too (format IMAGE or VIDEO), and newer clients show them under the GIF picker's Favorites.
 *
 * Runs once per account, after its favorites have loaded, then deletes the phone's copy.
 */
internal object MediaFavorites {
    @Volatile private var settings: SettingsAPI? = null

    /** Accounts already checked since the fix started, so a change to the favorites doesn't read the settings again. */
    private val checked = HashSet<Long>()

    fun start(settings: SettingsAPI) {
        this.settings = settings
    }

    fun stop() {
        synchronized(this) {
            settings = null
            checked.clear()
        }
    }

    /** Moves this account's favorites from the phone, if it has any left. Call once the account's favorites are loaded. */
    fun moveToAccount() {
        val store = settings ?: return
        val id = StoreStream.getUsers().me?.id ?: return
        synchronized(this) { if (!checked.add(id)) return }
        val key = "favoriteMedia_$id"
        if (!store.exists(key)) return
        val moved = ArrayList<FavoriteGif>()
        try {
            val array = JSONArray(store.getString(key, "[]"))
            var i = 0
            while (i < array.length()) {
                val each = array.optJSONObject(i++) ?: continue
                val url = each.optString("url")
                if (url.isEmpty()) continue
                val media = FavoriteGif(
                    url,
                    each.optString("src", url),
                    each.optBoolean("video"),
                    each.optInt("width"),
                    each.optInt("height"),
                    0,
                )
                if (!FrecencyStore.isFavoriteGif(media)) moved.add(media)
            }
        } catch (_: Exception) {
            // A list that can't be read has nothing to move.
        }
        // The phone's list is newest first, and each one added becomes the newest favorite: oldest go first.
        var i = moved.size - 1
        while (i >= 0) FrecencyStore.setFavoriteGif(moved[i--], true)
        store.remove(key)
        if (moved.isNotEmpty()) {
            com.aliucord.Logger("Fixes/Frecents").info("Moved ${moved.size} favorite pictures and videos to your account")
        }
    }
}
