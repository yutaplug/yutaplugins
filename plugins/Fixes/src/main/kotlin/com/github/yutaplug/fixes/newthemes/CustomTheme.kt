package com.github.yutaplug.fixes.newthemes

import android.os.Bundle
import com.aliucord.Logger
import com.aliucord.PluginManager
import com.github.yutaplug.fixes.ThemeUi

/**
 * What the Themes plugin's enabled custom themes set, so New themes leaves that alone and only colors the rest.
 *
 * Themes swaps most colors by value: wherever one of Discord's own colors shows up, it puts the theme's. A color New
 * themes replaced isn't Discord's anymore, so Themes wouldn't find it: those in [swapped] stay Discord's in the look's
 * table. [attrs] are theme attributes it sets itself, whatever they hold.
 */
internal class CustomTheme(
    private val swapped: Set<String>,
    private val attrs: Set<String>,
    val picture: Picture,
) {
    /** Where the custom theme draws its background picture (Themes' "Background transparency"). */
    enum class Picture {
        NONE,

        /** Behind the chat, and behind the settings pages with "Chat & Settings". Everything else has none. */
        CHAT,

        /** Behind the whole app: a Nitro gradient would cover it, or show instead of it. */
        EVERYWHERE,
    }

    /** The same for two themes that leave the same things to New themes. */
    val key: String = swapped.sorted().joinToString(",") + ";" + attrs.sorted().joinToString(",") + ";" + picture

    fun setsColor(name: String): Boolean = name in swapped

    /** Whether the theme attribute [name] shows the custom theme's color in [look]. */
    fun setsAttr(name: String, look: Look): Boolean {
        if (name in attrs) return true
        val source = SOURCES[name] ?: return false
        val color = when {
            !look.dark -> source.light
            look.nitro == null && look.base == BaseTheme.ONYX -> source.black
            else -> source.dark
        }
        return color in swapped
    }

    /** The colors 126.21's own dark, light and black themes give an attribute (`AppTheme_Dark`, `_Light`, `_Dark_Evil`). */
    private class Source(val dark: String, val light: String, val black: String = dark)

    companion object {
        const val PLUGIN = "Themes"
        private const val METHOD = "themedParts"

        /** Themes' setting for where its picture shows, what it is when never changed, and its "Full". */
        private const val TRANSPARENCY = "transparencyMode"
        private const val CHAT_ONLY = 1
        private const val FULL = 3

        private val SOURCES = mapOf(
            "colorBackgroundPrimary" to Source("primary_dark_600", "white", "black"),
            "colorBackgroundMobilePrimary" to Source("primary_dark_600", "primary_light_100"),
            "colorPrimary" to Source("primary_600", "white", "black"),
            "primary_600" to Source("primary_600", "white"),
            "colorBackgroundSecondary" to Source("primary_dark_630", "primary_light_130", "primary_800"),
            "colorBackgroundMobileSecondary" to Source("primary_dark_630", "white"),
            "toolbarColor" to Source("primary_630", "white", "primary_800"),
            "colorTabsBackground" to Source("primary_dark_800", "primary_light_130"),
            "primary_630" to Source("primary_630", "primary_light_100"),
            "colorBackgroundSecondaryAlt" to Source("primary_dark_660", "primary_light_160"),
            "colorBackgroundTertiary" to Source("primary_dark_700", "primary_light_200", "primary_700"),
            "primary_660" to Source("primary_660", "primary_light_160"),
            "primary_700" to Source("primary_700", "primary_light_200"),
            "primary_560" to Source("primary_560", "primary_light_230"),
            "colorBackgroundFloating" to Source("primary_dark_800", "white", "primary_600"),
            "primary_800" to Source("primary_800", "primary_200"),
            "notice_popup_bg" to Source("primary_700", "primary_100", "primary_800_alpha_90"),
            "colorBackgroundNestedFloating" to Source("primary_dark_630", "white"),
            "colorSurface" to Source("primary_dark_800", "white"),
            "colorPrimaryDark" to Source("primary_660", "primary_light_200", "primary_800"),
            SPOILER_ATTR to Source("primary_700", "primary_300"),
            SPOILER_PREVIEW_ATTR to Source("primary_600", "primary_300"),
            "colorInteractiveMuted" to Source("primary_dark_500", "primary_light_300"),
        )

        /** Whether the installed Themes can tell what it sets (1.0.11 and later); New themes can't run with an older one. */
        fun supported(): Boolean {
            val plugin = PluginManager.plugins[PLUGIN] ?: return true
            return try {
                plugin.javaClass.getMethod(METHOD, IntArray::class.java, IntArray::class.java)
                true
            } catch (_: NoSuchMethodException) {
                false
            }
        }

        /** What the enabled custom themes set now, or null when that's nothing New themes colors. */
        fun read(logger: Logger): CustomTheme? {
            val plugin = PluginManager.plugins[PLUGIN] ?: return null
            if (!PluginManager.isPluginEnabled(PLUGIN)) return null
            try {
                val colorNames = LinkedHashSet<String>()
                for (surface in Surface.values()) {
                    colorNames.addAll(surface.darkColors)
                    colorNames.addAll(surface.lightColors)
                }
                for (source in SOURCES.values) {
                    colorNames.add(source.dark)
                    colorNames.add(source.light)
                    colorNames.add(source.black)
                }
                val colors = ArrayList(colorNames)
                val attrs = ArrayList(SOURCES.keys)
                val answer = plugin.javaClass.getMethod(METHOD, IntArray::class.java, IntArray::class.java)
                    .invoke(plugin, ids(colors, "color"), ids(attrs, "attr")) as? Bundle ?: return null
                val swapped = chosen(colors, answer.getBooleanArray("colors"))
                val set = chosen(attrs, answer.getBooleanArray("attrs"))
                val picture = when {
                    !answer.getBoolean("wallpaper") -> Picture.NONE
                    // Read after asking: that's when Themes takes the setting over from Themer.
                    plugin.settings.getInt(TRANSPARENCY, CHAT_ONLY) == FULL -> Picture.EVERYWHERE
                    else -> Picture.CHAT
                }
                val nothing = swapped.isEmpty() && set.isEmpty() && picture == Picture.NONE
                return if (nothing) null else CustomTheme(swapped, set, picture)
            } catch (e: Throwable) {
                logger.error("Couldn't ask Themes what its theme sets", e)
                return null
            }
        }

        private fun ids(names: List<String>, type: String): IntArray {
            val ids = IntArray(names.size)
            var i = 0
            while (i < ids.size) {
                ids[i] = ThemeUi.resourceId(names[i], type)
                i++
            }
            return ids
        }

        private fun chosen(names: List<String>, flags: BooleanArray?): Set<String> {
            val result = HashSet<String>()
            if (flags == null) return result
            var i = 0
            while (i < names.size && i < flags.size) {
                if (flags[i]) result.add(names[i])
                i++
            }
            return result
        }
    }
}
