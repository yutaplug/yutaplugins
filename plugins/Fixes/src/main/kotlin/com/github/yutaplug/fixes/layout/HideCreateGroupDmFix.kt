package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.widgets.channels.memberlist.PrivateChannelMemberListItemGeneratorKt
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption

/**
 * Hides the "Create Group DM" row at the top of a DM's member list. Discord adds that row (and "Add Friends to DM" in
 * a group DM, the same row type) only when the generator's last flag is set, so clearing it leaves the list as it was.
 * It runs once each time the list's data changes, not per row.
 */
internal class HideCreateGroupDmFix :
    Fix(
        "HideCreateGroupDm",
        "Hide Create Group DM",
        "Hides the Create Group DM button at the top of a DM's member list.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    private val groupOption = FixOption(
        "hideCreateGroupDmInGroups",
        "Also in group DMs",
        "Hides the Add Friends to DM button at the top of a group DM's member list too.",
        false,
    )

    override val fixOptions get() = listOf(groupOption)

    override fun start(context: Context) {
        val generate = PrivateChannelMemberListItemGeneratorKt::class.java.declaredMethods
            .first { it.name == "generateGroupDmMemberListItems" }
        // generateGroupDmMemberListItems(channel, users, presences, applicationStreams, showAddMember)
        patcher.patch(
            generate,
            PreHook { call ->
                val channel = call.args[0] as Channel? ?: return@PreHook
                if (channel.D() == GROUP_DM && !isOptionOn(groupOption)) return@PreHook
                call.args[4] = false
            },
        )
    }

    override fun stop(context: Context) {}

    private companion object {
        const val GROUP_DM = 3
    }
}
