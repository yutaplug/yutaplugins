package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.items.ChannelListItemInvite
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channellist.ChannelListParts

/** Hides the "Invite members" button at the top of a server's channel list (its own list item). */
internal class HideInviteButtonFix :
    Fix(
        "HideInviteButton",
        "Hide invite button",
        "Hides the Invite members button at the top of a server's channel list.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    override fun start(context: Context) {
        ChannelListParts.watchList(patcher)
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            PreHook { call ->
                val model = call.args[0] as WidgetChannelListModel
                val items = model.items ?: return@PreHook
                if (items.none { it is ChannelListItemInvite }) return@PreHook
                call.args[0] = ChannelListParts.withItems(model, items.filter { it !is ChannelListItemInvite })
            },
        )
    }

    override fun stop(context: Context) {}

    /** The list is shown again, so the button goes or comes back right away. */
    override fun onToggled() = ChannelListParts.refreshList()
}
