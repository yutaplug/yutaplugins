package com.github.yutaplug.fixes.modernlayout

import android.graphics.drawable.Drawable
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channelmenu.ChannelRows

/** The menu from holding a channel on cards, under a smaller header without a line. */
internal class ChannelMenuCards(fix: Fix, sheet: AppBottomSheet, list: LinearLayout) :
    SheetCards<WidgetChannelsListItemChannelActions.Model>(fix, sheet, list, ChannelRows, topRoom = 12) {
    private val header = MenuHeader(list, ChannelRows, "channels_list_item_text_actions_icon", "channels_list_item_text_actions_title")
    private var isMuted = false

    override fun show(model: WidgetChannelsListItemChannelActions.Model) {
        isMuted = model.isMuted
        header.shapeIcon(model.guild != null)
        list.findViewById<View>(Utils.getResId(ChannelRows.DIVIDER, "id"))?.visibility = View.GONE
        arrange()
    }

    override fun newerText(row: TextView, key: String): String? = when (row.text.toString()) {
        "Favorite Channel", "Favorite DM" -> "Add to Favorites"
        "Unfavorite Channel", "Unfavorite DM" -> "Remove from Favorites"
        "Pin Channel" -> "Pin Channel to Top"
        "Clone Channel" -> "Duplicate Channel"
        "Copy ID" -> "Copy Channel ID"
        else -> null
    }

    override fun newerIcon(row: TextView, key: String): Drawable? {
        val name = when (key) {
            ChannelRows.PROFILE -> "user"
            ChannelRows.MARK_READ -> "eye"
            ChannelRows.MUTE -> if (isMuted) "bell" else "bellslash"
            ChannelRows.THREADS -> "thread"
            ChannelRows.EDIT -> "settings"
            ChannelRows.NOTIFICATIONS -> "channelnotification"
            ChannelRows.INVITE -> return ownIcon("ic_invite_people")
            ChannelRows.COPY_ID -> "idcard"
            ChannelRows.FAVORITE -> if (row.text.startsWith("Favorite")) "staroutline" else "star"
            ChannelRows.PIN, ChannelRows.PIN_DM -> "pin"
            ChannelRows.FOLLOW -> if (row.text.toString() == "Add to Channel List") "plusmedium" else "xlarge"
            ChannelRows.FOLLOW_NEWS -> "announcements"
            ChannelRows.COPY_LINK -> "link"
            ChannelRows.CLONE -> "copy"
            ChannelRows.PERMISSIONS -> "shielduser"
            ChannelRows.CLOSE_DM -> "xlarge"
            else -> return null
        }
        return ownIcon("new_icon_$name")
    }

    companion object {
        fun start(fix: Fix) = follow(fix, ChannelRows.setUp, ChannelRows) { sheet, list -> ChannelMenuCards(fix, sheet, list) }
    }
}
