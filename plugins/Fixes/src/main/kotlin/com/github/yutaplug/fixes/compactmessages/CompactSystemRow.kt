package com.github.yutaplug.fixes.compactmessages

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.discord.models.message.Message
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.newerfont.ChatText

/** A system message (someone joined, a pin, a boost) as a compact row: the time, a small icon and the text on one line. */
internal class CompactSystemRow private constructor(
    private val text: TextView,
    private val time: TextView,
    private val icon: View,
    private val autoModIcon: View,
) : View.OnLayoutChangeListener {
    fun show(message: Message) {
        CompactTime.show(time, message)
        // AutoMod's picture is bigger in Discord's layout, and covers the icon it's on top of.
        icon.visibility = if (autoModIcon.visibility == View.VISIBLE) View.INVISIBLE else View.VISIBLE
    }

    /** Puts the time on the text's first line. */
    override fun onLayoutChange(row: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
        val line = (text.parent as View).top + text.top + text.baseline
        time.translationY = (line - time.top - time.baseline).toFloat()
    }

    companion object {
        fun of(row: View): CompactSystemRow? = row.getTag(CompactRow.tagKey) as? CompactSystemRow

        fun make(row: View, style: CompactStyle) {
            if (row !is ConstraintLayout || CompactRow.tagKey == 0) return
            val text = row.findViewById<TextView>(id("system_text")) ?: return
            val time = row.findViewById<TextView>(id("system_timestamp")) ?: return
            val icon = row.findViewById<View>(id("system_icon")) ?: return
            val autoModIcon = row.findViewById<View>(id("system_icon_automod")) ?: return
            val content = text.parent as? ViewGroup ?: return
            if (content.parent !== row) return
            val context = row.context

            row.setPaddingRelative(row.paddingStart, ThemeUi.dp(context, 2), row.paddingEnd, 0)
            // Where the pictures of messages are.
            val iconLeft = style.avatarsLeft && CompactTime.leavesRoom(time)
            val timeParams = CompactTime.move(time, row, iconLeft)
            timeParams.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            time.layoutParams = timeParams

            for (picture in arrayOf(icon, autoModIcon)) {
                val params = picture.layoutParams as ConstraintLayout.LayoutParams
                params.width = ThemeUi.dp(context, CompactTime.PICTURE_DP)
                params.height = params.width
                if (iconLeft) {
                    params.startToStart = ConstraintLayout.LayoutParams.UNSET
                    params.endToStart = id("uikit_chat_guideline")
                } else {
                    params.startToStart = id("uikit_chat_guideline")
                }
                params.marginStart = 0
                params.marginEnd = if (iconLeft) ThemeUi.dp(context, CompactTime.PICTURE_GAP_DP) else 0
                params.topMargin = ThemeUi.dp(context, 1)
                picture.layoutParams = params
            }
            val contentParams = content.layoutParams as ConstraintLayout.LayoutParams
            contentParams.marginStart =
                if (iconLeft) 0 else ThemeUi.dp(context, CompactTime.PICTURE_DP + CompactTime.PICTURE_GAP_DP)
            contentParams.bottomMargin = ThemeUi.dp(context, 2)
            content.layoutParams = contentParams
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, ChatText.messageSp)

            val compact = CompactSystemRow(text, time, icon, autoModIcon)
            row.setTag(CompactRow.tagKey, compact)
            row.addOnLayoutChangeListener(compact)
        }

        private fun id(name: String) = Utils.getResId(name, "id")
    }
}
