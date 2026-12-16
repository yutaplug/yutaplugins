package com.github.yutaplug.fixes.discoverable

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.databinding.WidgetHomeBinding
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.PermissionUtils
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ServerDetails
import com.github.yutaplug.fixes.ServerDetailsLoader
import java.lang.ref.WeakReference

/**
 * Newer Discord's "Discoverable" under a channel's name at the top of the chat: messages in the channel can be shown
 * on web pages. The rule is the official app's (its `PinotEligibility`): a text, announcement or forum channel that
 * isn't age-restricted and that @everyone can see with its history, unless the server or the channel opted out of
 * both kinds of content. The app also only shows it in servers where Discord has turned this on, which it doesn't tell
 * 126.21; its texts speak of Discoverable servers, so the label is kept to those.
 */
internal class DiscoverableLabelFix :
    Fix(
        "DiscoverableLabel",
        "Discoverable label",
        "Shows \"Discoverable\" under the channel's name at the top of the chat when messages in the channel can be " +
            "shown on web pages.",
    ) {
    private var shownIn: WeakReference<WidgetHome>? = null
    private var openId = 0L

    override fun start(context: Context) {
        patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod(
                "configure",
                WidgetHome::class.java,
                WidgetHomeModel::class.java,
                WidgetHomeBinding::class.java,
            ),
            Hook { call ->
                val home = call.args[0] as WidgetHome
                val channel = (call.args[1] as WidgetHomeModel).channel
                openId = channel?.k() ?: 0L
                if (channel == null || !canBePublic(channel)) return@Hook
                shownIn = WeakReference(home)
                val details = ServerDetailsLoader.get(channel.i(), id) { showLater(channel) } ?: return@Hook
                if (isShared(channel, details)) home.setActionBarSubtitle(LABEL)
            },
        )
    }

    override fun stop(context: Context) {
        shownIn?.get()?.let { if (it.isAdded) it.setActionBarSubtitle(null as CharSequence?) }
        shownIn = null
    }

    /** The server's details came after the title was drawn. */
    private fun showLater(channel: Channel) {
        val home = shownIn?.get() ?: return
        if (openId != channel.k() || !home.isAdded) return
        val details = ServerDetailsLoader.get(channel.i(), id) {} ?: return
        if (isShared(channel, details)) home.setActionBarSubtitle(LABEL)
    }

    private fun canBePublic(channel: Channel): Boolean {
        val type = channel.D()
        if (type != Channel.GUILD_TEXT && type != Channel.GUILD_ANNOUNCEMENT && type != Channel.GUILD_FORUM) return false
        if (channel.r()) return false
        if (optedOut(channel, SUMMARIES_EXCLUDED) && optedOut(channel, MESSAGES_EXCLUDED)) return false
        val roles = StoreStream.getGuilds().roles[channel.i()] ?: return false
        return PermissionUtils.INSTANCE.canEveryoneRole(VIEW_AND_READ, channel, roles)
    }

    private fun isShared(channel: Channel, details: ServerDetails): Boolean {
        if ("DISCOVERABLE" !in details.features) return false
        val messages = "SWP_CHANNEL_MESSAGES_DISABLED" !in details.features && !optedOut(channel, MESSAGES_EXCLUDED)
        val summaries = "SWP_CHANNEL_SUMMARIES_DISABLED" !in details.features && !optedOut(channel, SUMMARIES_EXCLUDED)
        return messages || summaries
    }

    private fun optedOut(channel: Channel, flag: Long) = ((channel.g() ?: 0L) and flag) != 0L

    private companion object {
        const val LABEL = "Discoverable"

        /** Channel flags docs.discord.food doesn't list, from the official app (357.13). */
        const val SUMMARIES_EXCLUDED = 1L shl 24
        const val MESSAGES_EXCLUDED = 1L shl 25

        /** VIEW_CHANNEL and READ_MESSAGE_HISTORY. */
        const val VIEW_AND_READ = (1L shl 10) or (1L shl 16)
    }
}
