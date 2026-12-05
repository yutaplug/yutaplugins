package com.github.yutaplug.fixes.accounts

import com.aliucord.api.SettingsAPI
import com.discord.stores.StoreStream

/**
 * Each account's collapsed channel categories. Discord 126.21 keeps them in one list for the whole app
 * (`STORE_COLLAPSED_CATEGORIES_V2` in the collapsed categories store's preferences), and at every connection drops
 * the servers the account isn't in, so switching to another account lost the first one's collapsed categories.
 *
 * On a switch, the leaving account's list is saved in Fixes' settings under its user id, and the incoming account's
 * saved list is put in Discord's place before the app restarts, so the store loads it. An account with nothing saved
 * yet (the first switch after updating) keeps the shared list, as before.
 */
internal object CollapsedPerAccount {
    /** Discord's key, `StoreCollapsedChannelCategories.CACHE_KEY_COLLAPSED_CATEGORIES`. */
    private const val DISCORD_KEY = "STORE_COLLAPSED_CATEGORIES_V2"
    private const val SAVED_PREFIX = "accountCollapsedCategories_"

    /** Between Discord's entries (`serverId,categoryId,categoryId…`), which never contain it. */
    private const val SEPARATOR = ";"

    /** Saves the collapsed categories of the account that's logged in now, [userId]. */
    fun saveCurrent(settings: SettingsAPI, userId: Long) {
        if (userId == 0L) return
        val collapsed = StoreStream.getStoreChannelCategories().collapsedCategories ?: return
        val entries = StringBuilder()
        for ((serverId, categories) in collapsed) {
            if (categories.isEmpty()) continue
            if (entries.isNotEmpty()) entries.append(SEPARATOR)
            entries.append(serverId)
            for (category in categories) entries.append(',').append(category)
        }
        settings.setString(SAVED_PREFIX + userId, entries.toString())
    }

    /**
     * Puts [userId]'s saved collapsed categories where Discord reads them at startup. Written at once (not in the
     * background), since the app restarts right after. Blocking.
     */
    fun loadFor(settings: SettingsAPI, userId: Long) {
        if (!settings.exists(SAVED_PREFIX + userId)) return
        val saved = settings.getString(SAVED_PREFIX + userId, "")
        val entries = HashSet<String>()
        for (entry in saved.split(SEPARATOR)) if (entry.contains(',')) entries.add(entry)
        StoreStream.getStoreChannelCategories().prefs.edit().putStringSet(DISCORD_KEY, entries).commit()
    }
}
