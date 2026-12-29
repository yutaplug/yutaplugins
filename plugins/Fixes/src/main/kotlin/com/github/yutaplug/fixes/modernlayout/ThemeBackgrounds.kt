package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import android.graphics.Color
import com.github.yutaplug.fixes.ThemeUi

/**
 * The backgrounds a custom theme (Themes or Themer) gives Discord, for cards, the chat box and such to be filled with.
 * Without a custom theme there are none, and those keep newer Discord's shades ([ModernColors]).
 */
internal object ThemeBackgrounds {
    /**
     * Whether the custom theme sets a theme attribute, while New themes colors the app: then a color that isn't
     * Discord's own can also be that fix's. Null when it can't tell, and the color itself does.
     */
    @Volatile var isCustom: ((String) -> Boolean?)? = null

    /** Where to take the color from, the best first (this version's chat box has the first), each with Discord's own. */
    private val sources = arrayOf(
        "colorBackgroundSecondaryAlt" to intArrayOf(0x292B2F, 0xEBEDEF),
        "colorBackgroundTertiary" to intArrayOf(0x202225, 0xE3E5E8),
        "colorBackgroundSecondary" to intArrayOf(0x2F3136, 0x18191C, 0xF2F3F5),
        "colorBackgroundPrimary" to intArrayOf(0x36393F, 0x000000, 0xFFFFFF),
    )

    /** What most cards are on: pages and sheets have either of these. */
    private val pages = arrayOf("colorBackgroundPrimary", "colorBackgroundSecondary", "toolbarColor")

    /** For something on a page or sheet. */
    fun onPage(context: Context): Int? = on(context, *pages)

    /** The first background that can be told apart from all of [behind] (theme attributes), or null. */
    fun on(context: Context, vararg behind: String): Int? {
        for ((name, own) in sources) {
            val color = ThemeUi.color(context, name, 0)
            // A see-through one is for the theme's picture to show, and would add up with what's behind it.
            if (Color.alpha(color) != 0xFF || !isSet(name, color, own)) continue
            if (behind.all { differs(color, ThemeUi.color(context, it, 0)) }) return color
        }
        return null
    }

    private fun isSet(name: String, color: Int, own: IntArray): Boolean =
        isCustom?.invoke(name) ?: own.none { it == (color and 0xFFFFFF) }

    private fun differs(a: Int, b: Int): Boolean =
        Math.abs(Color.red(a) - Color.red(b)) + Math.abs(Color.green(a) - Color.green(b)) +
            Math.abs(Color.blue(a) - Color.blue(b)) >= VISIBLE

    /** How far apart two colors' reds, greens and blues are together, at least, for a card to show. */
    private const val VISIBLE = 9
}
