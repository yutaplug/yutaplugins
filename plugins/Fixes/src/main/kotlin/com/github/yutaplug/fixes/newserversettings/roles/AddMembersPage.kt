package com.github.yutaplug.fixes.newserversettings.roles

import com.aliucord.Utils
import com.discord.models.member.GuildMember
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.onboarding.PickRow
import com.google.android.material.button.MaterialButton
import org.json.JSONArray
import org.json.JSONObject

/** Gives a role to several members at once. Who's picked stays picked while you search for others. */
internal class AddMembersPage(guildId: Long, roleId: Long) : MemberListPage(guildId, roleId) {
    private val picked = LinkedHashSet<Long>()
    private var add: MaterialButton? = null
    private var sending = false

    override val titleText get() = StoredWords.of(linearLayout.context, "role_add_members_title", "Add members")
    override val subtitleText get() = role?.g() ?: ""

    override fun button(): MaterialButton {
        val made = primaryButton("") { send() }
        add = made
        showCount()
        return made
    }

    override fun onDestroyView() {
        add = null
        super.onDestroyView()
    }

    override fun belongs(member: GuildMember) = roleId !in member.roles

    override fun noteFor(found: Int, more: Boolean) = when {
        found == 0 -> if (query.isEmpty()) "Search to find members." else "Nobody without this role matches your search."
        more -> "Select up to $MOST. There are more, search to find them."
        else -> "Select up to $MOST. Search to find members who aren't listed."
    }

    override fun row(person: Person): PickRow {
        val row = plainRow(person)
        row.check.isChecked = person.id in picked
        row.view.setOnClickListener {
            when {
                sending || picked.remove(person.id) -> {}
                picked.size >= MOST -> Utils.showToast("You can only add $MOST at once")
                else -> picked.add(person.id)
            }
            row.check.isChecked = person.id in picked
            showCount()
        }
        return row
    }

    private fun showCount() {
        val button = add ?: return
        val word = StoredWords.of(button.context, "add", "Add")
        button.text = if (picked.isEmpty()) word else "$word (${picked.size})"
        button.isEnabled = picked.isNotEmpty() && !sending
    }

    private fun send() {
        if (sending || picked.isEmpty()) return
        sending = true
        showCount()
        val context = linearLayout.context
        val ids = JSONArray()
        // As text: they're too long for a number in JSON.
        for (id in picked) ids.put(id.toString())
        val count = ids.length()
        val body = JSONObject().put("member_ids", ids)
        val path = "/guilds/$guildId/roles/$roleId/members"
        CaptchaRequests.send({ ChannelListParts.activityOf(context) }, logger, path, "PATCH", body) { response, problem ->
            sending = false
            showCount()
            if (response == null) {
                Utils.showToast(problem ?: "Something went wrong", true)
            } else {
                RoleCounts.change(guildId, roleId, count)
                Utils.showToast(if (count == 1) "Added 1 member" else "Added $count members")
                if (open) ChannelListParts.activityOf(context)?.finish()
            }
        }
    }

    private companion object {
        /** The most Discord takes at once. */
        const val MOST = 30
    }
}
