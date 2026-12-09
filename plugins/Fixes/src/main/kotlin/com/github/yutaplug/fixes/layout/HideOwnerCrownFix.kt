package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderMember
import com.github.yutaplug.fixes.Fix

/**
 * Hides the crown next to the owner's name in the member list, of servers and of group DMs (both use the same row).
 * Discord sets the crown's visibility each time a row is bound, so it's hidden again right after; rows without the
 * crown are left alone.
 */
internal class HideOwnerCrownFix :
    Fix(
        "HideOwnerCrown",
        "Hide owner crown",
        "Hides the crown next to the owner's name in the member list of servers and group DMs.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    private val crownId by lazy { Utils.getResId("channel_members_list_item_group_owner_indicator", "id") }

    override fun start(context: Context) {
        patcher.patch(
            ChannelMembersListViewHolderMember::class.java.getDeclaredMethod(
                "bind",
                ChannelMembersListAdapter.Item.Member::class.java,
                Function0::class.java,
            ),
            Hook { call ->
                val member = call.args[0] as? ChannelMembersListAdapter.Item.Member ?: return@Hook
                if (!member.showOwnerIndicator) return@Hook
                (call.thisObject as RecyclerView.ViewHolder).itemView.findViewById<View>(crownId)?.visibility = View.GONE
            },
        )
    }

    override fun stop(context: Context) {}
}
