package com.github.yutaplug.fixes.newerfont

import com.github.yutaplug.fixes.newthemes.BaseTheme

/** How big a message's text is, and its color with it. [saved] is the option's value. */
internal enum class MessageLook(val saved: String, val label: String, val sp: Float) {
    /** Newer Discord, measured from its Rust app. */
    NEWER("newer", "Newer", 16f),

    /**
     * "Classic chat text size" in Discord 205 (from its code): smaller, with lines closer together, and in the normal
     * text color. Its names and times are as big as here.
     */
    CLASSIC("classic", "Classic", 14f),

    /** 126.21's own size, in newer Discord's color. */
    UNCHANGED("unchanged", "Unchanged", 13.75f),
    ;

    /** Between lines, or null to keep Discord's. */
    val lineSpacing: Float? get() = if (this == CLASSIC) 1.05f else null

    /**
     * Newer Discord's `text-strong` for the theme: its Rust app's messages have exactly that color in Dark, not the
     * web client's slightly darker `text-default`. Classic has the `textNormal` of Discord 205's themes.
     */
    fun color(theme: BaseTheme): Int {
        val classic = this == CLASSIC
        return when (theme) {
            BaseTheme.LIGHT -> if (classic) 0xFF313338 else 0xFF28282D
            BaseTheme.ASH -> if (classic) 0xFFDBDEE1 else 0xFFFFFFFF
            BaseTheme.DARK -> if (classic) 0xFFE4E5E8 else 0xFFFBFBFB
            BaseTheme.ONYX -> if (classic) 0xFFDDDEE1 else 0xFFDCDCDF
        }.toInt()
    }

    companion object {
        fun of(saved: String): MessageLook = values().firstOrNull { it.saved == saved } ?: NEWER
    }
}
