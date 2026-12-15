package com.github.yutaplug.fixes.largergroups

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.premium.PremiumTier
import com.discord.models.user.MeUser
import com.discord.stores.StoreStream
import com.discord.stores.StoreUser
import com.discord.utilities.view.ToastManager
import com.discord.widgets.channels.WidgetGroupInviteFriends
import com.discord.widgets.channels.invite.GroupInviteFriendsSheetViewModel
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderHeader
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import rx.Observable
import b.a.d.m as Toasts

/**
 * Newer Discord lets Nitro members fill a group DM up to 25 people (10 otherwise). 126.21 only gives staff 25: both
 * of its add-to-group screens get the cap when they're made (`WidgetGroupInviteFriends.Model` and
 * `GroupInviteFriendsSheetViewModel`), so the cap is raised there. Discord's servers still decide; an account
 * outside their rollout gets refused past 10.
 *
 * The "group is full" toast says "Groups have a 10 member limit." in every language, so with the raised cap it's
 * swapped for Discord's own "This group has a {number} member limit." with 25.
 */
internal class LargerGroupsFix :
    Fix(
        "LargerGroups",
        "Larger group DMs",
        "With Nitro, add up to 25 people to a group DM instead of 10, like newer Discord. Discord is still rolling " +
            "this out, so if your account doesn't have it yet, adding more than 10 is refused.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            WidgetGroupInviteFriends.Model::class.java.getDeclaredConstructor(
                com.discord.api.channel.Channel::class.java,
                String::class.java,
                Collection::class.java,
                List::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            ),
            PreHook { call -> raise(call.args, 5) },
        )
        patcher.patch(
            GroupInviteFriendsSheetViewModel::class.java.getDeclaredConstructor(
                Long::class.javaPrimitiveType,
                StoreUser::class.java,
                Int::class.javaPrimitiveType,
                Observable::class.java,
            ),
            PreHook { call -> raise(call.args, 2) },
        )

        // The toast helpers both screens show the full message with (a Fragment one and a Context one).
        val fullToast = Utils.getResId("group_dm_invite_full_sub", "string")
        patcher.patch(
            Toasts::class.java,
            "i",
            arrayOf(Fragment::class.java, INT, INT, INT),
            PreHook { call ->
                if (call.args[1] != fullToast || !hasNitro()) return@PreHook
                val fragment = call.args[0] as Fragment?
                val text = fragment?.context?.let { fullText(it) } ?: return@PreHook
                Toasts.j(fragment, text, 0, 4)
                call.result = null
            },
        )
        patcher.patch(
            Toasts::class.java,
            "g",
            arrayOf(
                Context::class.java,
                INT,
                INT,
                ToastManager::class.java,
                INT,
            ),
            PreHook { call ->
                if (call.args[1] != fullToast || !hasNitro()) return@PreHook
                val ctx = call.args[0] as Context? ?: return@PreHook
                Toasts.h(ctx, fullText(ctx), 0, null, 12)
                call.result = null
            },
        )

        // The add screen's "party is full" page has the same text written in its layout
        // (widget_group_invite_friends: the flipper's third page, a LinearLayout whose second child is the text).
        patcher.patch(
            WidgetGroupInviteFriends::class.java,
            "onViewBound",
            arrayOf(View::class.java),
            Hook { call ->
                if (!hasNitro()) return@Hook
                val root = call.args[0] as View
                val flipper = root.findViewById<ViewGroup>(Utils.getResId("group_invite_friends_view_flipper", "id"))
                    ?: return@Hook
                val page = flipper.getChildAt(FULL_PAGE) as? ViewGroup ?: return@Hook
                (page.getChildAt(1) as? TextView)?.text = fullText(root.context)
            },
        )

        // Like newer Discord, a Nitro wheel before a group DM's "Members — N" header while you have Nitro.
        val headerText = Utils.getResId("channel_members_list_item_header_text", "id")
        patcher.patch(
            ChannelMembersListViewHolderHeader::class.java,
            "bind",
            arrayOf(ChannelMembersListAdapter.Item.Header::class.java),
            Hook { call ->
                val header = call.args[0] as ChannelMembersListAdapter.Item.Header
                val holder = call.thisObject as ChannelMembersListViewHolderHeader
                val text = holder.itemView.findViewById<TextView>(headerText) ?: return@Hook
                // Discord uses this header type for a DM with one person too.
                val wanted = header.headerType == ChannelMembersListAdapter.Item.Header.Type.GROUP_DM &&
                    StoreStream.getChannelsSelected().selectedChannel?.D() == GROUP_DM &&
                    hasNitro()
                markHeader(text, wanted)
            },
        )
    }

    /** Adds or takes away the wheel; the header's text has no drawable of its own, so taking it away is a reset. */
    private fun markHeader(text: TextView, wanted: Boolean) {
        val current = text.compoundDrawablesRelative[0]
        if (wanted == (current != null)) return
        if (!wanted) {
            text.setCompoundDrawablesRelative(null, null, null, null)
            return
        }
        val ctx = text.context
        val wheel = ContextCompat.getDrawable(ctx, Utils.getResId("ic_nitro_wheel_16dp", "drawable"))?.mutate() ?: return
        wheel.setTint(text.currentTextColor)
        val size = text.textSize.toInt() + ThemeUi.dp(ctx, 2)
        wheel.setBounds(0, 0, size, size)
        text.compoundDrawablePadding = ThemeUi.dp(ctx, 4)
        text.setCompoundDrawablesRelative(wheel, null, null, null)
    }

    override fun stop(context: Context) {}

    private fun raise(args: Array<Any?>, index: Int) {
        val cap = args[index] as Int
        if (cap < NITRO_CAP && hasNitro()) args[index] = NITRO_CAP
    }

    private fun fullText(context: Context): String {
        val template = context.getString(Utils.getResId("group_dm_invite_full_sub2", "string"))
        return template.replace("{number}", NITRO_CAP.toString())
    }

    /**
     * Any Nitro tier (Basic, Classic, Nitro); boosts alone don't count. Read from MeUser's own field, since plugins
     * that fake Nitro patch its getter, and a faked tier would only be refused by Discord.
     */
    private fun hasNitro(): Boolean = try {
        val tier = tierField.get(StoreStream.getUsers().me)
        tier == PremiumTier.TIER_0 || tier == PremiumTier.TIER_1 || tier == PremiumTier.TIER_2
    } catch (error: Throwable) {
        logger.error("Could not read the Nitro tier", error)
        false
    }

    private val tierField by lazy { MeUser::class.java.getDeclaredField("premiumTier").apply { isAccessible = true } }

    private companion object {
        const val NITRO_CAP = 25
        const val FULL_PAGE = 2
        const val GROUP_DM = 3
        val INT: Class<Int> = Int::class.javaPrimitiveType!!
    }
}
