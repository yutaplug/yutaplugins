package com.github.yutaplug.fixes.alwaysanimate

import android.content.Context
import android.view.View
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.models.guild.Guild
import com.discord.models.member.GuildMember
import com.discord.models.user.User
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListAdapter
import com.discord.widgets.channels.memberlist.adapter.ChannelMembersListViewHolderMember
import com.discord.widgets.guilds.list.GuildListViewHolder
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.RoundAnimated

/**
 * Animated profile pictures and server icons always play. Discord asks for their still version everywhere but on
 * profiles and for the open server; here its own loading code gets the GIF instead, and everything that isn't
 * animated (a hash without [ANIMATED]) is left alone.
 *
 * The hooks are on what loads one picture into one row, not on the functions that build the links: those also run for
 * notifications, and for every loaded member whenever the member list changes.
 */
internal class AlwaysAnimateFix :
    Fix(
        "AlwaysAnimate",
        "Always animate",
        "Animated profile pictures play in chats, the member list, DMs and other lists, and animated server icons in " +
            "the server list, instead of only on profiles and for the server you're in. Uses more data and battery.",
    ) {
    private val avatars = FixOption(
        "alwaysAnimateAvatars",
        "Profile pictures",
        "In chats, the member list, DMs, the friends list and other lists of people.",
        true,
    )
    private val servers = FixOption("alwaysAnimateServers", "Server icons", "In the server list.", true)

    override val fixOptions get() = listOf(avatars, servers)

    override fun start(context: Context) {
        if (isOptionOn(avatars)) {
            animateUsers()
            animateDms()
            animateMembers()
        }
        if (isOptionOn(servers)) animateServers()
    }

    override fun stop(context: Context) {}

    /** Chat messages, replies, friends, voice channels and most other lists. */
    private fun animateUsers() {
        val image = ImageView::class.java
        val text = String::class.java
        val int = Int::class.javaPrimitiveType
        val detector = MGImages.ChangeDetector::class.java
        val users = IconUtils::class.java.declaredMethods.first {
            val types = it.parameterTypes
            it.name == "setIcon" && types.size == 9 && types[8] == GuildMember::class.java
        }
        val builder = users.parameterTypes[6]
        // Called by reflection: its builder is a Kotlin function, which can't be cast to one here.
        val load = IconUtils::class.java
            .getDeclaredMethod("setIcon", image, text, int, int, Boolean::class.javaPrimitiveType, builder, detector)
        val anySize = Utils.getResId("avatar_size_unrestricted", "dimen")
        patcher.patch(
            users,
            PreHook { call ->
                val member = (call.args[8] as GuildMember?)?.takeIf { it.hasAvatar() }
                val hash = if (member != null) member.avatarHash else call.args[3] as String?
                if (hash == null || !hash.startsWith(ANIMATED)) return@PreHook
                val view = call.args[0] as ImageView
                val sizeRes = call.args[5] as Int
                val size = if (sizeRes == anySize) null else view.resources.getDimensionPixelSize(sizeRes)
                val url = if (member != null) {
                    IconUtils.INSTANCE.getForGuildMember(member, size, true)
                } else {
                    IconUtils.getForUser(call.args[2] as Long?, hash, call.args[4] as Int?, true, size)
                }
                val side = size ?: 0
                RoundAnimated.apply(view)
                load.invoke(null, view, url, side, side, false, call.args[6], call.args[7])
                view.contentDescription = call.args[1] as String?
                call.result = null
            },
        )
    }

    /** DMs, which are loaded as their channel's icon. */
    private fun animateDms() {
        patcher.patch(
            IconUtils::class.java.getDeclaredMethod(
                "setIcon",
                ImageView::class.java,
                Channel::class.java,
                Int::class.javaPrimitiveType,
                MGImages.ChangeDetector::class.java,
            ),
            PreHook { call ->
                val channel = call.args[1] as Channel? ?: return@PreHook
                if (channel.D() != DM) return@PreHook
                val person: User = ChannelUtils.a(channel) ?: return@PreHook
                if (person.avatar?.startsWith(ANIMATED) != true) return@PreHook
                val view = call.args[0] as ImageView
                val detector = call.args[3] as MGImages.ChangeDetector
                IconUtils.setIcon(view, person, call.args[2] as Int, null, detector, null)
                view.contentDescription = ChannelUtils.c(channel)
                call.result = null
            },
        )
    }

    /** The member list, whose rows come with their picture's link. */
    private fun animateMembers() {
        val avatarId = Utils.getResId("channel_members_list_item_avatar", "id")
        patcher.patch(
            ChannelMembersListViewHolderMember::class.java.declaredMethods.first { it.name == "bind" },
            PreHook { call ->
                val row = call.args[0] as ChannelMembersListAdapter.Item.Member
                val still = row.avatarUrl ?: return@PreHook
                val name = still.lastIndexOf('/') + 1
                if (!still.startsWith(ANIMATED, name)) return@PreHook
                val dot = still.indexOf('.', name)
                if (dot < 0) return@PreHook
                val query = still.indexOf('?', dot)
                val size = if (query < 0) "" else still.substring(query)
                val url = still.substring(0, dot + 1) + IconUtils.ANIMATED_IMAGE_EXTENSION + size
                (call.thisObject as RecyclerView.ViewHolder).itemView.findViewById<View>(avatarId)?.let(RoundAnimated::apply)
                call.args[0] = ChannelMembersListAdapter.Item.Member(
                    row.userId,
                    row.guildId,
                    row.name,
                    row.isBot,
                    row.tagText,
                    row.tagVerified,
                    row.presence,
                    row.color,
                    url,
                    row.showOwnerIndicator,
                    row.premiumSince,
                    row.isApplicationStreaming,
                    row.canDisplayStatusEmoji,
                    row.userFlags,
                )
            },
        )
    }

    /** The server list. Discord plays the open server's icon itself: the second argument says whether to. */
    private fun animateServers() {
        patcher.patch(
            GuildListViewHolder.GuildViewHolder::class.java.getDeclaredMethod(
                "configureGuildIconImage",
                Guild::class.java,
                Boolean::class.javaPrimitiveType,
            ),
            PreHook { call -> call.args[1] = true },
        )
    }

    private companion object {
        /** What the hash of an animated picture starts with. */
        const val ANIMATED = "a_"

        /** The channel type of a DM with one person. */
        const val DM = 1
    }
}
