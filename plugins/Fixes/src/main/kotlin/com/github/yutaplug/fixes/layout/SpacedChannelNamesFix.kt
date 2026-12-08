package com.github.yutaplug.fixes.layout

import android.content.Context
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.github.yutaplug.fixes.Fix

/**
 * Server channel names with spaces instead of hyphens (plugin-support → plugin support), only where they're shown:
 * the channel list's text, voice and stage rows, and the chat's header (a thread's parent channel under its name).
 * The names themselves are untouched, so editing a channel, mentions and links still use the real name. Thread names
 * are typed freely, spaces and all, so their hyphens are kept.
 */
internal class SpacedChannelNamesFix :
    Fix(
        "CleanChannels",
        "Spaced channel names",
        "Shows server channel names with spaces instead of hyphens in the channel list and the chat's header, so " +
            "plugin-support reads as plugin support. Only the look changes: the names stay the same.",
    ) {
    override fun start(context: Context) {
        val rows = listOf(
            WidgetChannelsListAdapter.ItemChannelText::class.java to "channels_item_channel_name",
            WidgetChannelsListAdapter.ItemChannelVoice::class.java to "channels_item_voice_channel_name",
            WidgetChannelsListAdapter.ItemChannelStageVoice::class.java to "stage_channel_item_voice_channel_name",
        )
        for ((holder, idName) in rows) {
            val nameId = Utils.getResId(idName, "id")
            patcher.patch(
                holder.getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, ChannelListItem::class.java),
                Hook { call ->
                    val row = (call.thisObject as RecyclerView.ViewHolder).itemView
                    val name = row.findViewById<TextView>(nameId) ?: return@Hook
                    val text = name.text ?: return@Hook
                    if (text.indexOf('-') >= 0) name.text = spaced(text)
                },
            )
        }

        // The header's title and subtitle, made once per chat shown (not per frame or row).
        val headerData = WidgetHomeHeaderManager.HeaderData::class.java
        val title = headerData.getDeclaredField("title").apply { isAccessible = true }
        val subtitle = headerData.getDeclaredField("subtitle").apply { isAccessible = true }
        patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod("getHeaderData", WidgetHomeModel::class.java, Context::class.java),
            Hook { call ->
                val data = call.result ?: return@Hook
                val channel = (call.args[0] as WidgetHomeModel).channel ?: return@Hook
                if (channel.i() == 0L) return@Hook // DMs and group DMs
                val field = if (isThread(channel)) subtitle else title
                val text = field.get(data) as CharSequence? ?: return@Hook
                if (text.indexOf('-') >= 0) field.set(data, spaced(text))
            },
        )
    }

    override fun stop(context: Context) {}

    private fun spaced(text: CharSequence): String = text.toString().replace('-', ' ')

    private fun isThread(channel: Channel): Boolean {
        val type = channel.D()
        return type == 10 || type == 11 || type == 12
    }
}
