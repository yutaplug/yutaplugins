package com.github.yutaplug.fixes.showperms

import com.aliucord.wrappers.GuildRoleWrapper.Companion.permissions
import com.aliucord.wrappers.PermissionOverwriteWrapper.Companion.allowed
import com.aliucord.wrappers.PermissionOverwriteWrapper.Companion.denied
import com.aliucord.wrappers.PermissionOverwriteWrapper.Companion.id
import com.aliucord.wrappers.PermissionOverwriteWrapper.Companion.type
import com.discord.api.permission.PermissionOverwrite
import com.discord.models.guild.Guild
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.PermissionUtils

/** What roles and members can do in one channel or category of [guild], from what's loaded when it's made. */
internal class ChannelRights private constructor(
    private val guild: Guild,
    val name: String,
    val type: Int,
    private val changes: List<PermissionOverwrite>,
) {
    val isCategory get() = type == PermissionList.CATEGORY
    private val roles = StoreStream.getGuilds().roles[guild.id] ?: emptyMap()

    /** The roles the channel changes something for, the highest first, without @everyone. */
    val changedRoles: List<Long> = changes
        .filter { it.type == PermissionOverwrite.Type.ROLE && it.id != guild.id && roles.containsKey(it.id) }
        .sortedByDescending { roles[it.id]!!.i() }
        .map { it.id }

    val changedMembers: List<Long> = changes.filter { it.type == PermissionOverwrite.Type.MEMBER }.map { it.id }

    /** What the channel itself changes for a role or member. */
    fun changeFor(id: Long): PermissionList.Change {
        val found = changes.firstOrNull { it.id == id } ?: return PermissionList.Change.NONE
        return PermissionList.Change(found.allowed, found.denied)
    }

    fun ofRole(roleId: Long): Long = PermissionList.ofRole(
        roles[guild.id]?.permissions ?: 0L,
        roles[roleId]?.permissions ?: 0L,
        changeFor(guild.id),
        if (roleId == guild.id) PermissionList.Change.NONE else changeFor(roleId),
    )

    fun ofRoleInServer(roleId: Long): Long = PermissionList.ofRole(
        roles[guild.id]?.permissions ?: 0L,
        roles[roleId]?.permissions ?: 0L,
        PermissionList.Change.NONE,
        PermissionList.Change.NONE,
    )

    /** Null for someone who isn't loaded, or isn't in the server anymore: their roles aren't known. */
    fun ofMember(userId: Long): Long? = compute(userId, changes)

    fun ofMemberInServer(userId: Long): Long? = compute(userId, null)

    fun isTimedOut(userId: Long): Boolean =
        StoreStream.getGuilds().getMember(guild.id, userId)?.isCommunicationDisabled == true

    private fun compute(userId: Long, changes: List<PermissionOverwrite>?): Long? {
        val member = StoreStream.getGuilds().getMember(guild.id, userId)
        if (member == null && guild.ownerId != userId) return null
        return PermissionList.complete(
            PermissionUtils.computeNonThreadPermissions(userId, guild.id, guild.ownerId, member, roles, changes),
        )
    }

    companion object {
        /** Null when the channel is gone. */
        fun of(guildId: Long, channelId: Long): ChannelRights? {
            val guild = StoreStream.getGuilds().getGuild(guildId) ?: return null
            val channel = StoreStream.getChannels().getChannel(channelId) ?: return null
            return ChannelRights(guild, channel.p() ?: "", channel.D(), channel.v() ?: emptyList())
        }
    }
}
