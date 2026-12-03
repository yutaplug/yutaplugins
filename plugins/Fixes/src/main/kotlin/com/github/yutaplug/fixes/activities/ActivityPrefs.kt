package com.github.yutaplug.fixes.activities

import com.aliucord.api.SettingsAPI

/** How the activities sheet is shown, and the activities you favorited, saved in Fixes' settings. */
internal object ActivityPrefs {
    /** Set by [ActivitiesFix] when it starts. */
    var settings: SettingsAPI? = null

    var grid: Boolean
        get() = settings?.getBool(GRID_KEY, false) ?: false
        set(value) {
            settings?.setBool(GRID_KEY, value)
        }

    /** Favorited apps' ids, in the order they were favorited. */
    fun favorites(): List<Long> =
        (settings?.getString(FAVORITES_KEY, "") ?: "").split(',').mapNotNull { it.trim().toLongOrNull() }

    fun isFavorite(appId: Long): Boolean = appId in favorites()

    /** Adds or removes [appId]; returns whether it's a favorite now. */
    fun toggleFavorite(appId: Long): Boolean {
        val current = favorites().toMutableList()
        val now = if (current.remove(appId)) false else current.add(appId)
        settings?.setString(FAVORITES_KEY, current.joinToString(","))
        return now
    }

    private const val GRID_KEY = "activitiesGrid"
    private const val FAVORITES_KEY = "activitiesFavorites"
}
