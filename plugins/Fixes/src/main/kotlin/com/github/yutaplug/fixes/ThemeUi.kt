package com.github.yutaplug.fixes

import android.content.Context
import com.aliucord.Utils
import com.discord.utilities.color.ColorCompat

/** Sizes and theme colors shared by the fixes' screens and drawing. */
internal object ThemeUi {
    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    /** A Discord theme color by its attribute name, or [fallback] when the theme doesn't have it. */
    fun color(context: Context, attribute: String, fallback: Int): Int {
        val id = Utils.getResId(attribute, "attr")
        return if (id == 0) fallback else ColorCompat.getThemedColor(context, id)
    }

    /**
     * A faint version of the theme's text color, for lines and buttons. Discord's own colors for them
     * (`colorBackgroundModifier...`) are fixed greys, which custom themes can't change.
     */
    fun faint(context: Context): Int = (color(context, "colorInteractiveActive", -1) and 0xFFFFFF) or (0x1A shl 24)
}
