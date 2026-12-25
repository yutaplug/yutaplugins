package com.github.yutaplug.fixes.voicechannelmenu

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemStageVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.channelmenu.ChannelRows
import de.robv.android.xposed.XC_MethodHook

/**
 * Long-pressing a voice channel in 126.21 only does something for members who can manage it, and then jumps straight
 * to its settings. Discord's channel sheet (what text channels open) already works for voice channels, its Edit Channel
 * included, so a long press opens that, for everyone.
 *
 * Stage channels open it on their own, but the MuteVoiceAndStageChannels plugin mutes both on a long press instead. So
 * they get the same listener, and both get the sheet's Mute row, which Discord sets up for every channel but only shows
 * for text channels and categories.
 */
internal class VoiceChannelSheet :
    Fix(
        "VoiceChannelMenu",
        "Voice and stage channel menu",
        "Long-pressing a voice or stage channel opens the channel menu like a text channel, for everyone, with Mute Channel in it.",
    ) {
    override fun start(context: Context) {
        openOnHold(WidgetChannelsListAdapter.ItemChannelVoice::class.java) { (it as? ChannelListItemVoiceChannel)?.channel }
        openOnHold(WidgetChannelsListAdapter.ItemChannelStageVoice::class.java) { (it as? ChannelListItemStageVoiceChannel)?.channel }
        patcher.patch(
            ChannelRows.setUp,
            Hook { call ->
                val type = (call.args[0] as? WidgetChannelsListItemChannelActions.Model ?: return@Hook).channel.D()
                if (type != Channel.GUILD_VOICE && type != Channel.GUILD_STAGE_VOICE) return@Hook
                val root = (call.thisObject as WidgetChannelsListItemChannelActions).view ?: return@Hook
                root.findViewById<View>(Utils.getResId(ChannelRows.MUTE, "id"))?.visibility = View.VISIBLE
            },
        )
    }

    override fun stop(context: Context) {}

    /** At the highest priority, so last: other plugins set their own listener on the same rows. */
    private fun openOnHold(row: Class<out WidgetChannelsListAdapter.Item>, channelOf: (Any?) -> Channel?) {
        patcher.patch(
            row.getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    val channelId = (channelOf(call.args[1]) ?: return).k()
                    (call.thisObject as WidgetChannelsListAdapter.Item).itemView.setOnLongClickListener { view ->
                        val activity = ChannelListParts.activityOf(view.context) ?: return@setOnLongClickListener false
                        WidgetChannelsListItemChannelActions.show(activity.supportFragmentManager, channelId)
                        true
                    }
                }
            },
        )
    }
}
