package com.github.yutaplug.fixes.newicons

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import com.aliucord.PluginManager
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.Channel
import com.discord.databinding.WidgetHomeBinding
import com.discord.stores.StoreStream
import com.discord.widgets.channels.WidgetChannelTopic
import com.discord.widgets.channels.WidgetChannelTopicViewModel
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemTextChannel
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * Newer Discord's book icon for a server's rules channel (the one picked in its Community settings), in the channel
 * list, at the top of the chat and in the channel's details. Discord sets its own icon each time it draws any of
 * these, so nothing has to be put back for other channels.
 */
internal class RulesIcon(private val fix: Fix) {
    private var bitmap: Bitmap? = null

    private val rowIconId by lazy { Utils.getResId("channels_item_channel_hash", "id") }
    private val headerIconId by lazy { Utils.getResId("toolbar_icon", "id") }
    private val detailsIconId by lazy { Utils.getResId("channel_topic_channel_icon", "id") }

    fun start() {
        ChannelListParts.watchList(fix.patcher)
        fix.patcher.patch(
            WidgetChannelsListAdapter.ItemChannelText::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            Hook { call ->
                val channel = (call.args[1] as? ChannelListItemTextChannel)?.channel ?: return@Hook
                if (!isRules(channel)) return@Hook
                // The row colors its icon itself.
                show((call.thisObject as WidgetChannelsListAdapter.ItemChannelText).itemView, rowIconId, null)
            },
        )
        fix.patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod(
                "configure",
                WidgetHome::class.java,
                WidgetHomeModel::class.java,
                WidgetHomeBinding::class.java,
            ),
            Hook { call ->
                val channel = (call.args[1] as WidgetHomeModel).channel ?: return@Hook
                if (isRules(channel)) show((call.args[0] as WidgetHome).actionBarTitleLayout, headerIconId, ICON_COLOR)
            },
        )
        fix.patcher.patch(
            WidgetChannelTopic::class.java.getDeclaredMethod("configureUI", WidgetChannelTopicViewModel.ViewState::class.java),
            Hook { call ->
                val channel = when (val state = call.args[0]) {
                    is WidgetChannelTopicViewModel.ViewState.Guild.DefaultTopic -> state.channel
                    is WidgetChannelTopicViewModel.ViewState.Guild.Topic -> state.channel
                    else -> return@Hook
                }
                if (isRules(channel)) show((call.thisObject as WidgetChannelTopic).view, detailsIconId, ICON_COLOR)
            },
        )
        ChannelListParts.refreshList()
    }

    fun stop() {
        bitmap = null
        ChannelListParts.refreshList()
    }

    private fun isRules(channel: Channel): Boolean {
        val guildId = channel.i()
        return guildId != 0L && StoreStream.getGuilds().getGuild(guildId)?.rulesChannelId == channel.k()
    }

    private fun show(root: View?, iconId: Int, color: Int?) {
        val view = root?.findViewById<ImageView>(iconId) ?: return
        view.setImageDrawable(icon(color) ?: return)
    }

    private fun icon(color: Int?): Drawable? {
        val own = fix.resources ?: return null
        val icon = BitmapDrawable(own, bitmap(own) ?: return null)
        return (themed(icon) ?: icon).apply { if (color != null) setTint(color) }
    }

    /**
     * Decoded here instead of loaded as a drawable: the Themes plugin replaces icons by the drawable's number, which can
     * be one of Discord's icons too.
     */
    private fun bitmap(own: Resources): Bitmap? {
        bitmap?.let { return it }
        val id = own.getIdentifier(THEME_NAME, "drawable", "com.github.yutaplug.fixes")
        if (id == 0) return null
        return BitmapFactory.decodeResource(own, id)?.also { bitmap = it }
    }

    /** What the Themes plugin's theme (1.0.13 and later) shows instead of [icon], if anything. */
    private fun themed(icon: Drawable): Drawable? {
        val themes = PluginManager.plugins["Themes"] ?: return null
        if (!PluginManager.isPluginEnabled("Themes")) return null
        return try {
            themes.javaClass.getMethod("themedIcon", String::class.java, Drawable::class.java)
                .invoke(themes, THEME_NAME, icon) as? Drawable
        } catch (_: NoSuchMethodException) {
            null
        } catch (e: Throwable) {
            fix.logger.error("Couldn't ask Themes for the rules icon", e)
            null
        }
    }

    private companion object {
        /** The icon's file, and the name themes replace it by. */
        const val THEME_NAME = "ic_rules_channel"

        /** The color of 126.21's own channel icons, which is part of their drawables. */
        const val ICON_COLOR = 0xFFB9BBBE.toInt()
    }
}
