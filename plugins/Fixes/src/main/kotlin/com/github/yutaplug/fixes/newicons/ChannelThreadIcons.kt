package com.github.yutaplug.fixes.newicons

import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.stores.StoreStream
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * 126.21 gives a text or announcement channel with active threads another icon in the channel list (`ic_thread`,
 * `ic_channel_announcements_thread` and their locked and NSFW variants); newer Discord keeps the channel's own. The
 * row gets the icon it has without threads, which Newer icons replaces like any other.
 *
 * Newer icons' option for it. It has hooks of its own, so changing it needs no restart, unlike the icons.
 */
internal class ChannelThreadIcons(private val plugin: Fixes, private val patcher: FixPatcher) {
    private var running = false

    private val hashId by lazy { Utils.getResId("channels_item_channel_hash", "id") }

    private val text by lazy { ChannelIcons("ic_channel_text") }
    private val announcements by lazy { ChannelIcons("ic_channel_announcements") }

    fun turn(on: Boolean) {
        if (on == running) return
        running = on
        if (on) addHooks() else patcher.unpatchAll()
        ChannelListParts.refreshList()
    }

    private fun addHooks() {
        ChannelListParts.watchList(patcher)
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelText::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemTextChannel ?: return@Hook
                if (!item.hasActiveThreads) return@Hook
                val icons = when (item.channel.D()) {
                    // Forums use this row too, with one icon whether they have threads or not.
                    Channel.GUILD_FORUM -> return@Hook
                    Channel.GUILD_ANNOUNCEMENT -> announcements
                    else -> text
                }
                if (rulesIconShown(item)) return@Hook
                val icon = when {
                    item.channel.r() -> icons.nsfw
                    item.isLocked -> icons.locked
                    else -> icons.normal
                }
                if (icon == 0) return@Hook
                (call.thisObject as WidgetChannelsListAdapter.ItemChannelText).itemView
                    .findViewById<ImageView>(hashId)?.setImageResource(icon)
            },
        )
    }

    /** The Rules channel icon fix draws its book on the rules channel; leave that row to it. */
    private fun rulesIconShown(item: ChannelListItemTextChannel): Boolean {
        val rules = plugin.fixes.firstOrNull { it.id == "RulesIcon" } ?: return false
        if (!rules.started) return false
        val channel = item.channel
        return StoreStream.getGuilds().getGuild(channel.i())?.rulesChannelId == channel.k()
    }

    /** A kind of channel's icons without threads. */
    private class ChannelIcons(name: String) {
        val normal = find(name)
        val locked = find(name + "_locked")
        val nsfw = find(name + "_nsfw")

        // Not Utils.getResId: it mixes names up across types, and some of these are theme attributes too.
        private fun find(name: String) = Utils.appContext.resources.getIdentifier(name, "drawable", "com.discord")
    }

    companion object {
        val OPTION = FixOption(
            "newIconsNoThreads",
            "No threads icon on channels",
            "Channels with active threads keep their normal icon in the channel list, like the #, instead of getting a " +
                "threads icon.",
            true,
        )

        /** It was a fix of its own from 1.2.42 to 1.2.50, with this switch. */
        private const val OLD_SWITCH = "enabled_channelThreadIcons"

        /** Whoever turned the old switch off keeps it off, once. */
        fun mergeOldSwitch(settings: SettingsAPI) {
            if (!settings.exists(OLD_SWITCH)) return
            if (!settings.getBool(OLD_SWITCH, true)) settings.setBool(OPTION.key, false)
            settings.remove(OLD_SWITCH)
        }
    }
}
