package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.github.yutaplug.fixes.Fix

/**
 * Hides "Find or start a conversation" under Direct Messages. Discord shows it again each time it draws the channel
 * list (`WidgetChannelsList.configureUI`, whenever a server isn't selected), so it's hidden right after.
 */
internal class HideDmSearchFix :
    Fix(
        "HideDmSearch",
        "Hide DM search bar",
        "Hides the Find or start a conversation bar at the top of your Direct Messages.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    private val searchId by lazy { Utils.getResId("channels_list_search", "id") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            Hook { call ->
                val root = (call.thisObject as Fragment).view ?: return@Hook
                root.findViewById<View>(searchId)?.visibility = View.GONE
            },
        )
    }

    override fun stop(context: Context) {}
}
