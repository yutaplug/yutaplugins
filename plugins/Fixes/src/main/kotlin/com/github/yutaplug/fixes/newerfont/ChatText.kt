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
 * What newer Discord's chat has besides its font: names in semibold, and messages in the color and size of the picked
 * [look]. Discord never sets any of these again once a message row is made, so each row is changed only that once.
 */
internal class ChatText(private val fonts: GgSans, private val look: () -> MessageLook) {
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
        val look = look()
        // Any other color is a custom theme's, or the red of a message that wasn't sent, and stays.
        if (text.currentTextColor == DARK || text.currentTextColor == LIGHT) text.setTextColor(look.color(theme()))
        if (look == MessageLook.UNCHANGED) return
        // Another size is another plugin's.
        val normal =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MessageLook.UNCHANGED.sp, text.resources.displayMetrics)
        if (Math.abs(text.textSize - normal) >= 1f) return
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, look.sp)
        look.lineSpacing?.let { text.setLineSpacing(0f, it) }
    }

    private fun font(context: Context, name: String) =
        FontUtils.INSTANCE.getThemedFont(context, ThemeUi.resourceId(name, "attr"))

    private fun theme(): BaseTheme {
        val shown = NewThemesFix.active?.shown()
        return when {
            shown == null -> BaseTheme.fromSetting(StoreStream.getUserSettingsSystem().theme)
            // A Nitro theme is drawn over newer Discord's Dark or Light.
            shown.nitro != null -> if (shown.dark) BaseTheme.DARK else BaseTheme.LIGHT
            else -> shown.base
        }
    }

    companion object {
        /** 126.21's own colors for messages (`colorTextNormal`) in its dark themes and its light one. */
        private const val DARK = 0xFFDCDDDE.toInt()
        private const val LIGHT = 0xFF2E3338.toInt()

        /** Set while Newer font is on. */
        @Volatile var active: ChatText? = null

        /** The size of messages, for other texts in chat that should have the same. */
        val messageSp: Float get() = (active?.look?.invoke() ?: MessageLook.UNCHANGED).sp
    }
}
