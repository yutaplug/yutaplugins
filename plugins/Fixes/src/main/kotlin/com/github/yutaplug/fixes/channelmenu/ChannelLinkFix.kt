package com.github.yutaplug.fixes.channelmenu

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * 126.21 has no way to copy a channel's link. Newer Discord has Copy Link in the menu from holding a channel, under
 * Invite: `https://discord.com/channels/<server>/<channel>`. Categories and DMs have none.
 */
internal class ChannelLinkFix :
    Fix(
        "CopyLinks",
        "Copy channel link",
        "Adds Copy Link to the menu that opens when you hold a channel, like newer Discord.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        patcher.patch(
            ChannelRows.setUp,
            Hook { call ->
                val channel = (call.args[0] as? WidgetChannelsListItemChannelActions.Model ?: return@Hook).channel
                try {
                    addRow(call.thisObject as WidgetChannelsListItemChannelActions, channel)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Copy Link to the channel's menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun addRow(sheet: WidgetChannelsListItemChannelActions, channel: Channel) {
        val row = ChannelListParts.sheetRow(sheet, rowId, Utils.getResId(ChannelRows.INVITE, "id")) ?: return
        val guildId = channel.i()
        if (guildId == 0L || channel.D() == Channel.CATEGORY) {
            row.visibility = View.GONE
            return
        }
        row.visibility = View.VISIBLE
        ChannelListParts.label(row, "Copy Link", "ic_link_white_24dp")
        row.setOnClickListener {
            // Discord's own copy, with its "Copied to clipboard" toast.
            b.a.d.m.c(it.context, "https://discord.com/channels/$guildId/${channel.k()}", 0, 4)
            sheet.dismiss()
        }
    }
}
