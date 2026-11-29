package com.github.yutaplug.fixes.markdown

import android.graphics.Color
import com.aliucord.api.SettingsAPI
import java.util.Locale

/** A text size the user can change, saved as a string under [key] (a factor of normal message text). */
internal class SizeOption(val label: String, val sample: String, val key: String, val standard: Float) {
    fun read(settings: SettingsAPI): Float {
        val saved = settings.getString(key, "").trim().replace(',', '.').toFloatOrNull() ?: return standard
        // A NaN fails both comparisons too.
        return if (saved >= MarkdownLook.MIN_SIZE && saved <= MarkdownLook.MAX_SIZE) saved else standard
    }
}

/**
 * A color the user can set. It follows the theme until [switchKey] is on; [hexKey] keeps the last hex picked, so
 * going back to the theme color and then to "Custom" again offers it.
 */
internal class ColorOption(val label: String, val switchKey: String, val hexKey: String, val standard: String) {
    fun isCustom(settings: SettingsAPI) = settings.getBool(switchKey, false)

    fun hex(settings: SettingsAPI): String = MarkdownLook.cleanHex(settings.getString(hexKey, standard)) ?: standard

    /** The custom color, or null while the theme's is used. */
    fun custom(settings: SettingsAPI): Int? = if (isCustom(settings)) MarkdownLook.parseHex(hex(settings)) else null
}

/** What the Markdown fix lets the user change. Everything reads these when it draws, so changes show at once. */
internal object MarkdownLook {
    const val MIN_SIZE = 0.1f
    const val MAX_SIZE = 3f

    val heading1 = SizeOption("Heading 1 size", "# Heading", "header1Scale", 1.35f)
    val heading2 = SizeOption("Heading 2 size", "## Heading", "header2Scale", 1.2f)
    val heading3 = SizeOption("Heading 3 size", "### Heading", "header3Scale", 1f)
    val subtext = SizeOption("Subtext size", "-# Subtext", "subtextScale", 0.75f)
    val sizes = listOf(heading1, heading2, heading3, subtext)

    val headingColors = listOf(
        ColorOption("Heading 1 color", "customHeader1Color", "header1Color", "#FFFFFF"),
        ColorOption("Heading 2 color", "customHeader2Color", "header2Color", "#FFFFFF"),
        ColorOption("Heading 3 color", "customHeader3Color", "header3Color", "#FFFFFF"),
    )
    val bullets = ColorOption("Bullet color", "customBulletColor", "bulletColor", "#5865F2")

    /** `#RRGGBB` or `#AARRGGBB` in capitals, from what was typed (with or without the `#`), or null. */
    fun cleanHex(raw: String): String? {
        val digits = raw.trim().removePrefix("#").uppercase(Locale.ROOT)
        if (digits.length != 6 && digits.length != 8) return null
        var index = 0
        while (index < digits.length) {
            val c = digits[index++]
            if (!(c >= '0' && c <= '9') && !(c >= 'A' && c <= 'F')) return null
        }
        return "#$digits"
    }

    fun parseHex(hex: String): Int? = try {
        Color.parseColor(hex)
    } catch (_: IllegalArgumentException) {
        null
    }
}
