package com.github.yutaplug.fixes.serversettings

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.content.ContextCompat
import com.aliucord.wrappers.users.globalName
import com.discord.api.role.GuildRole
import com.discord.models.user.User
import com.discord.stores.StoreStream
import com.discord.utilities.channel.GuildChannelIconType
import com.discord.utilities.channel.GuildChannelIconUtilsKt
import com.discord.utilities.guilds.RoleUtils
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.images.MGImages
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.github.yutaplug.fixes.onboarding.PickRow

/** The roles, members and channels command permissions are for: their names, pictures and whether you can change them. */
internal class CommandTargets(val guildId: Long) {
    private val guild = StoreStream.getGuilds().getGuild(guildId)
    private val me = StoreStream.getUsers().me.id
    private val youOwnIt = guild?.isOwner(me) == true

    fun roles(): Map<Long, GuildRole> = StoreStream.getGuilds().roles[guildId] ?: emptyMap()

    fun isEveryone(id: Long, type: Int) = type == CommandRules.ROLE && id == guildId

    fun isAllChannels(id: Long, type: Int) = type == CommandRules.CHANNEL && id == CommandRules.allChannels(guildId)

    /** Its name, or null for what's gone, not loaded yet or a channel you can't see. */
    fun nameOf(id: Long, type: Int): String? = when (type) {
        CommandRules.ROLE -> if (id == guildId) "@everyone" else roles()[id]?.g()
        CommandRules.USER -> StoreStream.getUsers().users[id]?.let { nameOf(it) }
        CommandRules.CHANNEL -> when {
            id == CommandRules.allChannels(guildId) -> "All channels"
            !hasInChannel(id, VIEW_CHANNEL) -> null
            else -> StoreStream.getChannels().getChannel(id)?.p()
        }
        else -> null
    }

    fun nameOf(user: User): String =
        StoreStream.getGuilds().getMember(guildId, user.id)?.nick?.takeIf { it.isNotEmpty() }
            ?: user.globalName?.takeIf { it.trim().isNotEmpty() }
            ?: user.username

    /** Smaller text next to the name: a member's username, a channel's category. */
    fun detailOf(id: Long, type: Int): String = when (type) {
        CommandRules.USER -> StoreStream.getUsers().users[id]?.username ?: ""
        CommandRules.CHANNEL -> {
            val channels = StoreStream.getChannels()
            channels.getChannel(id)?.u()?.takeIf { it != 0L }?.let { channels.getChannel(it) }?.p() ?: ""
        }
        else -> ""
    }

    /** Why Discord wouldn't let you change an override for it, or null when it does. */
    fun lockOf(id: Long, type: Int): String? = when {
        youOwnIt || isEveryone(id, type) -> null
        type == CommandRules.ROLE ->
            if (youAreAbove(roles()[id])) null else "You can only change this for roles below your highest one"
        type == CommandRules.USER -> when {
            id == me -> "You can't change this for yourself"
            guild?.isOwner(id) == true || !youAreAbove(highestRoleOf(id)) -> "You can only change this for members below you"
            else -> null
        }
        else -> null
    }

    /** Why adding an override for it isn't possible or does nothing, or null when it's fine. */
    fun cantAdd(id: Long, type: Int): String? = when (type) {
        CommandRules.ROLE -> {
            val role = roles()[id]
            if (role != null && role.h() and ADMINISTRATOR != 0L) ADMINS_CAN else lockOf(id, type)
        }
        CommandRules.USER -> if (guild?.isOwner(id) == true || isAdmin(id)) ADMINS_CAN else lockOf(id, type)
        else -> if (isAllChannels(id, type) || hasInChannel(id, MANAGE_ROLES)) null else "You need Manage Permissions in this channel"
    }

    private fun highestRoleOf(userId: Long): GuildRole? =
        RoleUtils.getHighestRole(roles(), StoreStream.getGuilds().getMember(guildId, userId))

    private fun youAreAbove(role: GuildRole?) = RoleUtils.rankIsHigher(highestRoleOf(me), role)

    private fun isAdmin(userId: Long): Boolean {
        val all = roles()
        return StoreStream.getGuilds().getMember(guildId, userId)?.roles?.any { (all[it]?.h() ?: 0L) and ADMINISTRATOR != 0L } == true
    }

    private fun hasInChannel(id: Long, permission: Long) =
        (StoreStream.getPermissions().permissionsByChannel[id] ?: 0L) and permission != 0L

    /** Draws a role's shield in its color, a member's picture, or a channel's icon. */
    fun showIcon(icon: SimpleDraweeView, id: Long, type: Int) {
        val context = icon.context
        val plain = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)
        when (type) {
            CommandRules.USER -> {
                val user = StoreStream.getUsers().users[id] ?: return
                AvatarShape.applyOrRound(icon)
                MGImages.setImage(icon, avatarOf(user))
            }
            CommandRules.ROLE -> {
                val color = roles()[id]?.b() ?: 0
                icon.setImageDrawable(PickRow.discordIcon(context, "ic_role_24dp", if (color == 0) plain else color or (0xFF shl 24)))
            }
            else -> icon.setImageDrawable(channelIcon(context, id, plain))
        }
    }

    /** All channels get a text channel's. */
    private fun channelIcon(context: Context, id: Long, color: Int): Drawable? {
        val channel = StoreStream.getChannels().getChannel(id)
        val icon = if (channel == null) {
            GuildChannelIconUtilsKt.mapGuildChannelTypeToIcon(GuildChannelIconType.Text.INSTANCE)
        } else {
            GuildChannelIconUtilsKt.guildChannelIcon(channel)
        }
        return ContextCompat.getDrawable(context, icon)?.mutate()?.apply { setTint(color) }
    }

    private fun avatarOf(user: User): String? {
        val member = StoreStream.getGuilds().getMember(guildId, user.id)
        return if (member != null && member.hasAvatar()) {
            IconUtils.INSTANCE.getForGuildMember(member, AVATAR_PIXELS, false)
        } else {
            IconUtils.getForUser(user, false, AVATAR_PIXELS)
        }
    }

    companion object {
        private const val ADMINISTRATOR = 1L shl 3
        private const val VIEW_CHANNEL = 1L shl 10
        private const val MANAGE_ROLES = 1L shl 28
        private const val AVATAR_PIXELS = 128
        private const val ADMINS_CAN = "Administrators can always use every command"

        /** How much of a row is left visible when it can't be changed. */
        private const val LOCKED_ALPHA = 0.5f

        fun canManage(guildId: Long): Boolean =
            (StoreStream.getPermissions().guildPermissions[guildId] ?: 0L) and MANAGE_ROLES != 0L

        fun fade(locked: Boolean, vararg views: View) {
            for (view in views) view.alpha = if (locked) LOCKED_ALPHA else 1f
        }
    }
}
