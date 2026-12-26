package com.github.yutaplug.fixes.modernlayout

import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.discord.widgets.channels.list.WidgetChannelsListItemThreadActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channelmenu.ThreadRows

/** The menu from holding a thread or a forum post on cards, like a channel's ([ChannelMenuCards]). */
internal class ThreadMenuCards(fix: Fix, sheet: AppBottomSheet, list: LinearLayout) :
    SheetCards<WidgetChannelsListItemThreadActions.Model>(fix, sheet, list, ThreadRows, topRoom = 12) {
    private val header =
        MenuHeader(list, ThreadRows, "channels_list_item_thread_actions_icon", "channels_list_item_thread_actions_title")
    private var isMuted = false
    private var isPost = false

    init {
        dressArchiveRow()
        calmLeaveRow()
    }

    /** Archive Settings has its icon in a view of its own, which nothing sets again. */
    private fun dressArchiveRow() {
        val row = list.findViewById<ViewGroup>(Utils.getResId(ThreadRows.ARCHIVE, "id")) ?: return
        val icon = row.getChildAt(0) as? ImageView ?: return
        ownIcon("new_icon_clock")?.let { icon.setImageDrawable(it) }
        icon.imageTintList = ColorStateList.valueOf(ModernColors.strong(context))
        icon.setPaddingRelative(0, 0, ThemeUi.dp(context, ICON_GAP), 0)
    }

    /** Leave is red in 126.21. In newer Discord only Delete is. */
    private fun calmLeaveRow() {
        val normal = list.findViewById<TextView>(Utils.getResId(ThreadRows.EDIT, "id"))?.textColors ?: return
        list.findViewById<TextView>(Utils.getResId(ThreadRows.LEAVE, "id"))?.setTextColor(normal)
    }

    override fun show(model: WidgetChannelsListItemThreadActions.Model) {
        isMuted = model.isMuted
        isPost = ThreadRows.isPost(model)
        header.shapeIcon(model.guild != null)
        ThreadRows.hideDividers(list)
        arrange()
    }

    override fun newerText(row: TextView, key: String): String? = when (key) {
        // Without the thread's name, which is right above it.
        ThreadRows.MUTE -> string(if (isMuted) "unmute_thread" else if (isPost) "mute_forum_post" else "mute_thread")
        ThreadRows.COPY_ID -> if (row.text.toString() == "Copy ID") "Copy Thread ID" else null
        else -> null
    }

    override fun newerIcon(row: TextView, key: String): Drawable? {
        val name = when (key) {
            ThreadRows.MARK_READ -> "eye"
            ThreadRows.MUTE -> if (isMuted) "bell" else "bellslash"
            ThreadRows.NOTIFICATIONS -> "channelnotification"
            ThreadRows.COPY_LINK -> "link"
            ThreadRows.EDIT -> "settings"
            ThreadRows.TAGS -> "pencil"
            ThreadRows.UNARCHIVE -> "clock"
            ThreadRows.LOCK -> "lock"
            ThreadRows.JOIN -> "userplus"
            ThreadRows.CLOSE -> "circlex"
            ThreadRows.PIN -> "pin"
            ThreadRows.DELETE -> "trash"
            ThreadRows.LEAVE -> "doorexit"
            ThreadRows.COPY_ID -> "idcard"
            else -> return null
        }
        return ownIcon("new_icon_$name")
    }

    companion object {
        fun start(fix: Fix) = follow(fix, ThreadRows.setUp, ThreadRows) { sheet, list -> ThreadMenuCards(fix, sheet, list) }
    }
}
