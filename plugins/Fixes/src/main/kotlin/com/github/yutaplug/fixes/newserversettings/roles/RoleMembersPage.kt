package com.github.yutaplug.fixes.newserversettings.roles

import android.view.View
import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.discord.models.member.GuildMember
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.serversettings.CommandRules
import com.github.yutaplug.fixes.serversettings.CommandTargets
import org.json.JSONArray
import org.json.JSONObject

/** Who has a role. With the right to, you can take it away from them and give it to others ([AddMembersPage]). */
internal class RoleMembersPage(guildId: Long, roleId: Long) : MemberListPage(guildId, roleId) {
    /** Whether Discord said who has it. It names 100 at most. */
    private var loaded = false
    private var problem: String? = null

    override val titleText get() = role?.g() ?: StoredWords.of(linearLayout.context, "members", "Members")
    override val subtitleText get() = StoredWords.of(linearLayout.context, "role", "Role")

    /** Bots' roles, the boosters' and such are given by Discord itself. */
    private val isManaged get() = role?.e() == true

    private fun canChange() =
        !isManaged && role != null && CommandTargets.canManage(guildId) && targets.lockOf(roleId, CommandRules.ROLE) == null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        if (loaded) return refresh()
        ServerPages.load(
            { ids(JSONArray(ServerPages.get("/guilds/$guildId/roles/$roleId/member-ids") ?: "[]")) },
            { found ->
                loaded = true
                problem = null
                if (found.isNotEmpty()) StoreStream.getGatewaySocket().requestGuildMembers(guildId, null, found, null)
                refresh()
            },
            { e ->
                logger.error("Couldn't load a role's members", e)
                problem = "Couldn't load all members: ${e.message}"
                refresh()
            },
        )
    }

    private fun ids(json: JSONArray): List<Long> {
        val found = ArrayList<Long>()
        var at = 0
        while (at < json.length()) json.optString(at++).toLongOrNull()?.let { found.add(it) }
        return found
    }

    /** The first ones come from the role's own list. */
    override fun ask() {
        if (query.isNotEmpty()) super.ask()
    }

    override fun firstRow(): PickRow? {
        if (!canChange()) return null
        val context = linearLayout.context
        val row = PickRow(context, StoredWords.of(context, "role_add_members_button", "Add Members"), "")
        row.icon.setImageDrawable(PickRow.discordIcon(context, "ic_add_circle", RoleCards.iconColor(context)))
        RoleCards.putAtEnd(row, RoleCards.arrow(context))
        row.view.setOnClickListener { Utils.openPageWithProxy(context, AddMembersPage(guildId, roleId)) }
        return row
    }

    override fun belongs(member: GuildMember) = roleId in member.roles

    override fun noteFor(found: Int, more: Boolean): String {
        val lines = ArrayList<String>()
        problem?.let { lines.add(it) }
        val all = RoleCounts.of(guildId, roleId) ?: 0
        when {
            found == 0 && query.isNotEmpty() -> lines.add("Nobody with this role matches your search.")
            found == 0 && !loaded && problem == null -> lines.add("Loading members…")
            found == 0 && all == 0 && problem == null -> lines.add("Nobody has this role.")
            query.isEmpty() && (more || all > found) -> lines.add("There are more. Search to find them.")
        }
        if (isManaged) {
            lines.add(StoredWords.of(linearLayout.context, "role_remove_member_managed", MANAGED))
        }
        return lines.joinToString("\n")
    }

    override fun row(person: Person): PickRow {
        val row = plainRow(person)
        row.check.visibility = View.INVISIBLE
        if (!canChange()) return row
        val context = linearLayout.context
        val remove = ImageView(context)
        remove.setImageDrawable(PickRow.discordIcon(context, "ic_delete_circle", RoleCards.iconColor(context)))
        remove.contentDescription = StoredWords.of(context, "remove", "Remove")
        RoleCards.putAtEnd(row, remove)
        remove.setOnClickListener { askToRemove(person) }
        return row
    }

    private fun askToRemove(person: Person) {
        val context = linearLayout.context
        val manager = ChannelListParts.activityOf(context)?.supportFragmentManager ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle(StoredWords.of(context, "role_remove_member_confirm_title", "Remove member"))
            .setDescription("Remove ${person.name} from the role ${role?.g() ?: ""}?")
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                remove(person)
            }
            .show(manager, "RoleMemberRemove")
    }

    private fun remove(person: Person) {
        val context = linearLayout.context
        val path = "/guilds/$guildId/members/${person.id}/roles/$roleId"
        CaptchaRequests.send({ ChannelListParts.activityOf(context) }, logger, path, "DELETE", JSONObject()) { response, problem ->
            if (response == null) {
                Utils.showToast(problem ?: "Something went wrong", true)
            } else {
                // The list follows once Discord says that their roles changed.
                RoleCounts.change(guildId, roleId, -1)
                Utils.showToast("Removed ${person.name}")
            }
        }
    }

    private companion object {
        const val MANAGED = "Members cannot be manually added or removed from this role"
    }
}
