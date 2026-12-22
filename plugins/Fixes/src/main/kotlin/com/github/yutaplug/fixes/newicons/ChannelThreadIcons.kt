package com.github.yutaplug.fixes.newicons

import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.github.yutaplug.fixes.Fix

/**
 * 126.21 gives a text channel with active threads the threads icon (`ic_thread`, `ic_thread_locked`) in the channel
 * list; newer Discord keeps the channel's own #. Those two drawables also stand for real threads elsewhere, so they
 * can't be swapped in `new_icons.txt` like the channel-list-only NSFW and announcement variants: the row gets the text
 * channel's icon here instead.
 */
internal class ChannelThreadIcons(private val fix: Fix) {
    private val hashId by lazy { Utils.getResId("channels_item_channel_hash", "id") }

    // Not Utils.getResId: it mixes names up across types, and these may be theme attributes too.
    private val textIcon by lazy { Utils.appContext.resources.getIdentifier("ic_channel_text", "drawable", "com.discord") }
    private val lockedIcon by lazy { Utils.appContext.resources.getIdentifier("ic_channel_text_locked", "drawable", "com.discord") }

    fun start() {
        fix.patcher.patch(
            WidgetChannelsListAdapter.ItemChannelText::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemTextChannel ?: return@Hook
                // Forums and announcement channels use this row too, with icons of their own.
                val type = item.channel.D()
                if (type == Channel.GUILD_FORUM || type == Channel.GUILD_ANNOUNCEMENT) return@Hook
                // NSFW channels' variant is swapped in the icon list.
                if (!item.hasActiveThreads || item.channel.r()) return@Hook
                if (rulesIconShown(item)) return@Hook
                val icon = if (item.isLocked) lockedIcon else textIcon
                if (icon == 0) return@Hook
                (call.thisObject as WidgetChannelsListAdapter.ItemChannelText).itemView
                    .findViewById<ImageView>(hashId)?.setImageResource(icon)
            },
        )
    }

    /** The Rules channel icon fix draws its book on the rules channel; leave that row to it. */
    private fun rulesIconShown(item: ChannelListItemTextChannel): Boolean {
        val rules = fix.plugin.fixes.firstOrNull { it.id == "RulesIcon" } ?: return false
        if (!rules.started) return false
        val channel = item.channel
        return StoreStream.getGuilds().getGuild(channel.i())?.rulesChannelId == channel.k()
    }
}
