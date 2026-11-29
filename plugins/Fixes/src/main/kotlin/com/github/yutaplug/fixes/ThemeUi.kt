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
}
