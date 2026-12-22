package com.github.yutaplug.fixes.channelflash

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.stores.SelectedChannelAnalyticsLocation
import com.discord.stores.StoreChannelsSelected
import com.discord.utilities.channel.ChannelSelector
import com.github.yutaplug.fixes.Fix

/**
 * To open a channel, Discord first switches to its server and only then says which channel. In between it already
 * starts working out, on another thread, what that server shows: the channel that was open there last. When that's
 * done before the right channel is set, it's shown for a moment first. For a DM with none opened before, that's no
 * channel at all, which opens the DM list over the whole screen.
 *
 * Here the server's channel is set before switching to it, so there's only one thing to work out.
 */
internal class ChannelFlashFix :
    Fix(
        "ChannelFlash",
        "Flash when opening channels",
        "Opening a channel or DM no longer sometimes shows the DM list, or the channel that was open there before, " +
            "for a moment first.",
    ) {
    private val selections by lazy {
        StoreChannelsSelected::class.java.getDeclaredField("userChannelSelections").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        // Runs once per opened channel, on the stores' own thread. The one returning Object is what's called.
        val open = Class.forName("com.discord.utilities.channel.ChannelSelector\$gotoChannel\$1")
        val guild = open.getDeclaredField("\$guildId").apply { isAccessible = true }
        val channel = open.getDeclaredField("\$channelId").apply { isAccessible = true }
        val peekParent = open.getDeclaredField("\$peekParent").apply { isAccessible = true }
        val location = open.getDeclaredField("\$analyticsLocation").apply { isAccessible = true }
        patcher.patch(
            open.declaredMethods.first { it.name == "invoke" && it.returnType == Any::class.java },
            PreHook { call ->
                try {
                    val chosen = StoreChannelsSelected.UserChannelSelection.SelectedChannel(
                        channel.getLong(call.thisObject),
                        peekParent.get(call.thisObject) as Long?,
                        location.get(call.thisObject) as SelectedChannelAnalyticsLocation?,
                    )
                    @Suppress("UNCHECKED_CAST")
                    val byGuild = selections.get(ChannelSelector.getInstance().stream.`channelsSelected$app_productionGoogleRelease`)
                        as MutableMap<Long, StoreChannelsSelected.UserChannelSelection>
                    val guildId = guild.getLong(call.thisObject)
                    val current = byGuild[guildId] as? StoreChannelsSelected.UserChannelSelection.SelectedChannel
                    // Already the one: Discord leaves it as it is too.
                    if (current?.channelId != chosen.channelId) byGuild[guildId] = chosen
                } catch (e: Throwable) {
                    logger.error("Couldn't set the channel before its server", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}
}
