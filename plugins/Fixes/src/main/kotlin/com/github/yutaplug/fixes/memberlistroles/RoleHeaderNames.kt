package com.github.yutaplug.fixes.memberlistroles

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.api.role.GuildRole
import com.discord.stores.StoreChannelMembers
import com.discord.stores.StoreStream
import com.discord.utilities.lazy.memberlist.ChannelMemberList
import com.discord.utilities.lazy.memberlist.MemberListRow
import com.github.yutaplug.fixes.Fix

/**
 * When a role is renamed, Discord rebuilds only the member rows of the server's member lists, so the role's header
 * keeps its old name until the list is loaded again (in practice, until a restart). Its headers are remade with the
 * new name before the lists are published.
 */
internal class RoleHeaderNames :
    Fix(
        "MemberListRoleNames",
        "Role names in the member list",
        "Fixes a renamed role keeping its old name in the member list until the app is restarted.",
    ) {
    private val listsField by lazy {
        StoreChannelMembers::class.java.getDeclaredField("memberLists").apply { isAccessible = true }
    }
    private val groupsField by lazy {
        ChannelMemberList::class.java.getDeclaredField("groups").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        // Before Discord's own handler, which publishes the lists; StoreGuilds already has the new role by then.
        patcher.patch(
            StoreChannelMembers::class.java.getDeclaredMethod("handleGuildRoleCreateOrUpdate", java.lang.Long.TYPE),
            PreHook { call ->
                try {
                    renameHeaders(call.thisObject as StoreChannelMembers, call.args[0] as Long)
                } catch (e: Throwable) {
                    logger.error("Couldn't update the member list's role names", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun renameHeaders(store: StoreChannelMembers, guildId: Long) {
        val roles: Map<Long, GuildRole> =
            StoreStream.getGuilds().`getGuildRolesInternal$app_productionGoogleRelease`()[guildId] ?: return
        @Suppress("UNCHECKED_CAST")
        val lists = (listsField.get(store) as Map<Long, Map<String, ChannelMemberList>>)[guildId] ?: return
        for (list in lists.values) {
            val rows = list.rows
            var index = 0
            while (index < rows.size) {
                val renamed = renamed(rows[index], roles)
                if (renamed != null) rows[index] = renamed
                index++
            }
            @Suppress("UNCHECKED_CAST")
            val groups = groupsField.get(list) as Map<String, MemberListRow>
            if (groups.values.any { renamed(it, roles) != null }) {
                val fresh = LinkedHashMap<String, MemberListRow>(groups)
                for ((id, header) in groups) renamed(header, roles)?.let { fresh[id] = it }
                groupsField.set(list, fresh)
            }
        }
    }

    /** A copy of [row] with its role's current name, when it's a role header whose name is out of date. */
    private fun renamed(row: MemberListRow?, roles: Map<Long, GuildRole>): MemberListRow? {
        val header = row as? MemberListRow.RoleHeader ?: return null
        val name = roles[header.roleId]?.g() ?: return null
        if (name == header.roleName) return null
        return MemberListRow.RoleHeader(header.roleId, name, header.memberCount)
    }
}
