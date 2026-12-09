package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.widgets.channels.memberlist.GuildMemberListItemGeneratorKt
import com.github.yutaplug.fixes.Fix

/**
 * Hides the "Invite Members" row at the top of a server's member list. Discord only adds it when the flag saying you
 * can create invites is set; turning that flag off leaves the rest of the list as it was (thread lists always pass it
 * off, so their Join/Leave row is unaffected).
 */
internal class HideMemberListInviteFix :
    Fix(
        "HideMemberListInvite",
        "Hide invite in member list",
        "Hides the Invite Members button at the top of a server's member list.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    override fun start(context: Context) {
        val generate = GuildMemberListItemGeneratorKt::class.java.declaredMethods.first { it.name == "generateGuildMemberListItems" }
        // generateGuildMemberListItems(memberList, guild, channel, roles, canInvite, isThreadJoined, guilds, emojis)
        patcher.patch(generate, PreHook { call -> call.args[4] = false })
    }

    override fun stop(context: Context) {}
}
