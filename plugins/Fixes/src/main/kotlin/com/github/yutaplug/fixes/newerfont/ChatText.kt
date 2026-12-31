package com.github.yutaplug.fixes.newerfont

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.utilities.font.FontUtils
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.newthemes.BaseTheme
import com.github.yutaplug.fixes.newthemes.NewThemesFix

/**
 * What newer Discord's chat has besides its font: names in semibold, and messages in a brighter color and, while
 * [biggerText] says so, a bigger size. Discord never sets any of these again once a message row is made, so each row is
 * changed only that once.
 */
internal class ChatText(private val fonts: GgSans, private val biggerText: () -> Boolean) {
    private val textId by lazy { Utils.getResId("chat_list_adapter_item_text", "id") }
    private val nameIds by lazy {
        intArrayOf(
            Utils.getResId("chat_list_adapter_item_text_name", "id"),
            Utils.getResId("chat_list_adapter_item_text_decorator_reply_name", "id"),
        )
    }

    fun dressRow(row: View) {
        row.findViewById<TextView>(textId)?.let { dressText(it) }

        // Another font for normal text (a theme's, or the system's) keeps its names too.
        val normal = font(row.context, "font_primary_normal") ?: return
        if (normal !== fonts.get(GgSans.Weight.MEDIUM)) return
        val semibold = font(row.context, "font_primary_semibold") ?: return
        for (id in nameIds) row.findViewById<TextView>(id)?.typeface = semibold
    }

    /** [text] is a message's, or made from its layout. */
    fun dressText(text: TextView) {
        // Any other color is a custom theme's, or the red of a message that wasn't sent, and stays.
        if (text.currentTextColor == DARK || text.currentTextColor == LIGHT) text.setTextColor(color())
        if (!biggerText()) return
        // Another size is another plugin's.
        val normal = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, DISCORD_SP, text.resources.displayMetrics)
        if (Math.abs(text.textSize - normal) < 1f) text.setTextSize(TypedValue.COMPLEX_UNIT_SP, NEWER_SP)
    }

    private fun font(context: Context, name: String) =
        FontUtils.INSTANCE.getThemedFont(context, ThemeUi.resourceId(name, "attr"))

    /**
     * Newer Discord's `text-strong` for the theme: its Rust app's messages have exactly that color in Dark, not the
     * web client's slightly darker `text-default`.
     */
    private fun color(): Int {
        val look = NewThemesFix.active?.shown()
        val theme = when {
            look == null -> BaseTheme.fromSetting(StoreStream.getUserSettingsSystem().theme)
            // A Nitro theme is drawn over newer Discord's Dark or Light.
            look.nitro != null -> if (look.dark) BaseTheme.DARK else BaseTheme.LIGHT
            else -> look.base
        }
        return when (theme) {
            BaseTheme.LIGHT -> 0xFF28282D
            BaseTheme.ASH -> 0xFFFFFFFF
            BaseTheme.DARK -> 0xFFFBFBFB
            BaseTheme.ONYX -> 0xFFDCDCDF
        }.toInt()
    }

    companion object {
        /** 126.21's own colors for messages (`colorTextNormal`) in its dark themes and its light one. */
        private const val DARK = 0xFFDCDDDE.toInt()
        private const val LIGHT = 0xFF2E3338.toInt()

        /** A message's text size in 126.21's layout, and in newer Discord (measured from its Rust app). */
        private const val DISCORD_SP = 13.75f
        private const val NEWER_SP = 16f

        /** Set while Newer font is on. */
        @Volatile var active: ChatText? = null

        /** The size of messages, for other texts in chat that should have the same. */
        val messageSp: Float get() = if (active?.biggerText?.invoke() == true) NEWER_SP else DISCORD_SP
    }
}
