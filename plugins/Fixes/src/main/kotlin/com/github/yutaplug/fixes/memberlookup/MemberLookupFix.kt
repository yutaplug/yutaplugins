package com.github.yutaplug.fixes.memberlookup

import android.content.Context
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.api.CommandsAPI
import com.aliucord.entities.CommandContext
import com.discord.api.commands.ApplicationCommandType
import com.discord.stores.StoreStream
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * `/profile`, which opens the profile of the member picked in its user option. Discord's own picker does the search: it
 * asks the server for members matching what's typed, so it also finds those it hasn't loaded yet.
 */
internal class MemberLookupFix :
    Fix(
        "MemberLookup",
        "Look up members",
        "Adds the /profile command: type a name, pick someone from the list, and send it to open their profile. Finds " +
            "everyone in the server, also people who haven't sent anything. Only you see it.",
    ) {
    override fun start(context: Context) {
        val member = Utils.createCommandOption(
            ApplicationCommandType.USER,
            OPTION,
            "Whose profile to open",
            required = true,
        )
        plugin.commandsApi.registerCommand(COMMAND, "Look up a member and open their profile", member) { ctx -> open(ctx) }
    }

    override fun stop(context: Context) {
        plugin.commandsApi.unregisterCommand(COMMAND)
    }

    private fun open(ctx: CommandContext): CommandsAPI.CommandResult {
        val userId = try {
            ctx.getLong(OPTION)
        } catch (e: NumberFormatException) {
            null
        }
        if (userId == null) return CommandsAPI.CommandResult("Pick someone from the list that shows while you type.", null, false)
        val channelId = ctx.channelId
        val screen = ctx.context
        // Commands run on a background thread.
        Utils.mainThread.post {
            val activity = ChannelListParts.activityOf(screen) ?: OpenActivities.front() as? FragmentActivity
            if (activity != null) {
                val serverId = StoreStream.getChannels().getChannel(channelId)?.i() ?: 0L
                // With the server, the sheet also shows their roles and nickname there.
                WidgetUserSheet.show(userId, channelId, activity.supportFragmentManager, serverId.takeIf { it != 0L })
            }
        }
        // Nothing to say in the chat.
        return CommandsAPI.CommandResult(null, null, false)
    }

    private companion object {
        const val COMMAND = "profile"
        const val OPTION = "user"
    }
}
