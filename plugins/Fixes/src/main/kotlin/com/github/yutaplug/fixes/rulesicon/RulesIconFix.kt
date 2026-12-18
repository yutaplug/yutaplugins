package com.github.yutaplug.fixes.rulesicon

import android.content.Context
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
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * Newer Discord's book icon for a server's rules channel (the one picked in its Community settings), in the channel
 * list, at the top of the chat and in the channel's details. Discord sets its own icon each time it draws any of
 * these, so nothing has to be put back for other channels.
 */
internal class RulesIconFix :
    Fix(
        "RulesIcon",
        "Rules channel icon",
        "Shows a server's rules channel with newer Discord's book icon instead of a #.",
    ) {
    override val alsoReplaces get() = listOf("UITweaks")

    private val styleChoice = FixChoice(
        "rulesIconStyle",
        "Icon",
        "New is today's rounded book, Old is the sharper one from before. Match Newer icons shows the new one only while " +
            "Newer icons (or the NewIcons plugin) is on.",
        listOf("New" to STYLE_NEW, "Old" to STYLE_OLD, "Match Newer icons" to STYLE_MATCH),
        STYLE_NEW,
    )

    override val fixChoices get() = listOf(styleChoice)

    private val bitmaps = HashMap<String, Bitmap>()

    private val rowIconId by lazy { Utils.getResId("channels_item_channel_hash", "id") }
    private val headerIconId by lazy { Utils.getResId("toolbar_icon", "id") }
    private val detailsIconId by lazy { Utils.getResId("channel_topic_channel_icon", "id") }

    override fun start(context: Context) {
        ChannelListParts.watchList(patcher)
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelText::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChannelListItem::class.java),
            Hook { call ->
                val channel = (call.args[1] as? ChannelListItemTextChannel)?.channel ?: return@Hook
                if (!isRules(channel)) return@Hook
                // The row colors its icon itself.
                show((call.thisObject as WidgetChannelsListAdapter.ItemChannelText).itemView, rowIconId, null)
            },
        )
        patcher.patch(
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
        patcher.patch(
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

    override fun stop(context: Context) {
        bitmaps.clear()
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
        val own = resources ?: return null
        val isNew = when (choiceOf(styleChoice)) {
            STYLE_OLD -> false
            STYLE_MATCH -> newIconsOn()
            else -> true
        }
        val bitmap = bitmap(own, if (isNew) THEME_NAME else "ic_rules_channel_old") ?: return null
        val icon = BitmapDrawable(own, bitmap)
        return (themed(icon) ?: icon).apply { if (color != null) setTint(color) }
    }

    /** Fixes' Newer icons, or the old NewIcons plugin it replaced. */
    private fun newIconsOn(): Boolean {
        val fix = plugin.fixes.firstOrNull { it.id == "NewIcons" }
        return (fix != null && fix.started) || PluginManager.isPluginEnabled("NewIcons")
    }

    /**
     * Decoded here instead of loaded as a drawable: plugins that replace icons (NewIcons, Themes) go by the drawable's
     * number, which can be one of Discord's icons too.
     */
    private fun bitmap(own: Resources, name: String): Bitmap? {
        bitmaps[name]?.let { return it }
        val id = own.getIdentifier(name, "drawable", "com.github.yutaplug.fixes")
        if (id == 0) return null
        return BitmapFactory.decodeResource(own, id)?.also { bitmaps[name] = it }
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
            logger.error("Couldn't ask Themes for the rules icon", e)
            null
        }
    }

    private companion object {
        const val STYLE_NEW = "new"
        const val STYLE_OLD = "old"
        const val STYLE_MATCH = "newicons"

        /** The new icon's file, and the name themes replace the icon by, whichever style is picked. */
        const val THEME_NAME = "ic_rules_channel"

        /** The color of 126.21's own channel icons, which is part of their drawables. */
        const val ICON_COLOR = 0xFFB9BBBE.toInt()
    }
}
