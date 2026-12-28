package com.github.yutaplug.fixes.channelmenu

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.utilities.permissions.PermissionUtils
import com.discord.widgets.announcements.WidgetChannelFollowSheet
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * Following an announcement channel sends its posts to a channel in a server of yours. 126.21 offers that only in place
 * of the chat box, so not in channels you can write in: their menu gets a row that opens the same sheet.
 */
internal class FollowRowFix :
    Fix(
        "FollowAnnouncements",
        "Follow announcement channels",
        "Adds Follow to the menu that opens when you hold an announcement channel you can post in, to get its posts in " +
            "a server of yours. In the ones you can't post in, Discord already has a Follow button at the bottom.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        patcher.patch(
            ChannelRows.setUp,
            Hook { call ->
                val model = call.args[0] as? WidgetChannelsListItemChannelActions.Model ?: return@Hook
                try {
                    bind(call.thisObject as WidgetChannelsListItemChannelActions, model)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Follow to the channel's menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun bind(sheet: WidgetChannelsListItemChannelActions, model: WidgetChannelsListItemChannelActions.Model) {
        val channel = model.channel
        val canFollow = channel.D() == ANNOUNCEMENTS && PermissionUtils.INSTANCE.hasAccessWrite(channel, model.permissions)
        if (!canFollow) {
            // The sheet can be set up again for a channel that has changed.
            sheet.view?.findViewById<View>(rowId)?.visibility = View.GONE
            return
        }
        val row = ChannelListParts.sheetRow(sheet, rowId, Utils.getResId(ChannelRows.INVITE, "id")) ?: return
        row.visibility = View.VISIBLE
        ChannelListParts.label(row, "Follow", "ic_channel_announcements")
        row.setOnClickListener {
            val manager = sheet.parentFragmentManager
            sheet.dismiss()
            WidgetChannelFollowSheet.show(manager, channel.k(), channel.i())
        }
    }

    private companion object {
        /** The channel type. */
        const val ANNOUNCEMENTS = 5
    }
}
