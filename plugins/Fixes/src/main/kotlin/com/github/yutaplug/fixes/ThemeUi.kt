package com.github.yutaplug.fixes

import android.content.Context
import com.aliucord.Utils
import com.discord.utilities.color.ColorCompat
import java.util.concurrent.ConcurrentHashMap

/** Sizes and theme colors shared by the fixes' screens and drawing. */
internal object ThemeUi {
    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    /**
     * Attribute ids by name. Not `Utils.getResId`: it remembers a name with the first type any plugin asked for, and
     * the primary_... names are colors too, whose id isn't an attribute's (text in such a color was invisible).
     */
    private val attributes = ConcurrentHashMap<String, Int>()

    private fun attributeId(name: String): Int = attributes[name]
        ?: Utils.appContext.resources.getIdentifier(name, "attr", "com.discord").also { attributes[name] = it }

    /** A Discord theme color by its attribute name, or [fallback] when the theme doesn't have it. */
    fun color(context: Context, attribute: String, fallback: Int): Int {
        val id = attributeId(attribute)
        return if (id == 0) fallback else ColorCompat.getThemedColor(context, id)
    }

    /**
     * A faint version of the theme's text color, for lines and buttons. Discord's own colors for them
     * (`colorBackgroundModifier...`) are fixed greys, which custom themes can't change.
     */
    fun faint(context: Context): Int = (color(context, "colorInteractiveActive", -1) and 0xFFFFFF) or (0x1A shl 24)
}
