package com.github.yutaplug.fixes.modernlayout

import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.Guideline
import com.aliucord.Utils
import com.discord.app.AppBottomSheet
import com.discord.utilities.images.MGImages
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channelmenu.ChannelRows

/** The menu from holding a channel on cards, under a smaller header without a line. */
internal class ChannelMenuCards(fix: Fix, sheet: AppBottomSheet, list: LinearLayout) :
    SheetCards<WidgetChannelsListItemChannelActions.Model>(fix, sheet, list, ChannelRows, topRoom = 12) {
    private val icon: ImageView? = list.findViewById(Utils.getResId("channels_list_item_text_actions_icon", "id"))
    private var isMuted = false

    init {
        // The line under the header.
        list.getChildAt(1)?.let { if (ChannelRows.isTop(it)) it.visibility = View.GONE }
        val title = list.findViewById<TextView>(Utils.getResId("channels_list_item_text_actions_title", "id"))
        title?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        list.findViewById<Guideline>(Utils.getResId("uikit_sheet_header_guideline", "id"))
            ?.setGuidelineBegin(ThemeUi.dp(context, SIDE + ICON_SIZE + ICON_SPACE))
        // Between the menu's edge and the title, so these margins are its place.
        (icon?.parent as? View)?.let { frame ->
            val params = frame.layoutParams as? ViewGroup.MarginLayoutParams ?: return@let
            params.width = ThemeUi.dp(context, ICON_SIZE)
            params.height = params.width
            params.marginStart = ThemeUi.dp(context, SIDE)
            params.marginEnd = ThemeUi.dp(context, ICON_SPACE)
            frame.layoutParams = params
            icon.layoutParams = icon.layoutParams.also {
                it.width = params.width
                it.height = params.height
            }
        }
    }

    override fun show(model: WidgetChannelsListItemChannelActions.Model) {
        isMuted = model.isMuted
        // A server's icon is a rounded square. The one of a DM is a profile picture.
        val inServer = model.guild != null
        icon?.let { MGImages.setRoundingParams(it, if (inServer) ThemeUi.dp(context, 14).toFloat() else 0f, !inServer, null, null, null) }
        list.findViewById<View>(Utils.getResId(ChannelRows.DIVIDER, "id"))?.visibility = View.GONE
        arrange()
    }

    override fun newerText(row: TextView, key: String): String? = when (row.text.toString()) {
        "Favorite Channel" -> "Add to Favorites"
        "Unfavorite Channel" -> "Remove from Favorites"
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
            ChannelRows.FAVORITE -> if (row.text.toString() == "Favorite Channel") "staroutline" else "star"
            ChannelRows.PIN, ChannelRows.PIN_DM -> "pin"
            ChannelRows.FOLLOW -> if (row.text.toString() == "Add to Channel List") "plusmedium" else "xlarge"
            ChannelRows.COPY_LINK -> "link"
            ChannelRows.CLONE -> "copy"
            ChannelRows.CLOSE_DM -> "xlarge"
            else -> return null
        }
        return ownIcon("new_icon_$name")
    }

    companion object {
        private const val ICON_SIZE = 48
        private const val ICON_SPACE = 12

        fun start(fix: Fix) = follow(fix, ChannelRows.setUp, ChannelRows) { sheet, list -> ChannelMenuCards(fix, sheet, list) }
    }
}
