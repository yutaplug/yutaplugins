package com.github.yutaplug.themes

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import android.util.SparseIntArray

/**
 * Discord's colors as its APK has them, whatever recolors the app: Fixes' New themes replaces color resources under the
 * app's own [Resources], and [CanonicalColors] read through those would learn its colors as Discord's.
 */
internal object OriginalColors {
    private val known = SparseIntArray()

    /** The original value of the color resource [id], or null when it has none. */
    @Synchronized
    fun valuesOf(context: Context, ids: IntArray): Array<Int?> {
        if (ids.any { it != 0 && known.find(it) == null }) {
            ColorEngine.bypass {
                read(context) { color ->
                    ids.forEach { id -> if (id != 0) color(id)?.let { known.put(id, it) } }
                }
            }
        }
        return Array(ids.size) { known.find(ids[it]) }
    }

    /** Runs [block] with a reader of original colors. Opens the APK's resources again, so read many at once. */
    fun <T> read(context: Context, block: ((Int) -> Int?) -> T): T {
        val resources = runCatching { untouched(context) }
            .onFailure { logger.warn("Themes: couldn't open Discord's own colors (${it.message})") }
            .getOrNull() ?: context.resources
        // Not Discord's theme: an application context has Android's default one, so selectors made of Discord's theme
        // attributes never had a value in Themer's table. With one, they take the names of the colors they point to
        // (switch_thumb_color that of primary_dark_300), and a theme setting those colors no longer changes them.
        val theme = resources.newTheme().apply {
            applyStyle(android.R.style.Theme_DeviceDefault_Light_DarkActionBar, true)
        }
        return block { id ->
            runCatching {
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= 23) resources.getColor(id, theme) else resources.getColor(id)
            }.getOrNull()
        }
    }

    /** New resources over the APK alone, the way Aliucord opens a plugin's. */
    private fun untouched(context: Context): Resources {
        val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
        val cookie = AssetManager::class.java
            .getMethod("addAssetPath", String::class.java)
            .invoke(assets, context.applicationInfo.sourceDir) as Int
        check(cookie != 0) { "Android refused the APK" }
        @Suppress("DEPRECATION")
        return Resources(assets, context.resources.displayMetrics, context.resources.configuration)
    }
}
