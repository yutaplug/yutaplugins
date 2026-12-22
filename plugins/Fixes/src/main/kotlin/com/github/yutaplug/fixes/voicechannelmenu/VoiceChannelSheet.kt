package com.github.yutaplug.fixes.voicechannelmenu

import android.content.Context
import android.content.ContextWrapper
import androidx.fragment.app.FragmentActivity
import com.aliucord.patcher.Hook
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.github.yutaplug.fixes.Fix

/**
 * Long-pressing a voice channel in 126.21 only does something for members who can manage it, and then jumps straight
 * to its settings. Discord's channel sheet (what text channels open) already works for voice channels, its Edit Channel
 * included, so a long press opens that, for everyone.
 */
internal class VoiceChannelSheet :
    Fix(
        "VoiceChannelMenu",
        "Voice channel menu",
        "Long-pressing a voice channel opens the channel menu like a text channel, for everyone.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelVoice::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemVoiceChannel ?: return@Hook
                val channelId = item.channel.k()
                (call.thisObject as WidgetChannelsListAdapter.ItemChannelVoice).itemView.setOnLongClickListener { view ->
                    val activity = activity(view.context) ?: return@setOnLongClickListener false
                    WidgetChannelsListItemChannelActions.show(activity.supportFragmentManager, channelId)
                    true
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun activity(context: Context): FragmentActivity? {
        var current = context
        while (current !is FragmentActivity) current = (current as? ContextWrapper)?.baseContext ?: return null
        return current
    }
}
