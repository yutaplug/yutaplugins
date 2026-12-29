package com.github.yutaplug.fixes.builtincommands

import com.aliucord.Logger
import com.discord.api.channel.Channel
import com.discord.api.commands.ApplicationCommandType
import com.discord.api.commands.CommandChoice
import com.discord.api.permission.Permission
import com.discord.models.commands.ApplicationCommandOption
import com.discord.stores.StoreStream
import com.discord.utilities.permissions.ManageUserContext
import com.discord.utilities.permissions.PermissionUtils
import com.discord.utilities.time.ClockFactory
import com.github.yutaplug.fixes.builtincommands.CommandParts.string
import org.json.JSONObject

/** `/kick`, `/ban` and `/timeout`. */
internal class ModerationCommands(private val logger: Logger) {
    private enum class Action { KICK, BAN, TIMEOUT }

    val all: List<NewCommand> = listOf(
        NewCommand(
            -11L,
            "kick",
            string("command_kick_description", "Kick user"),
            listOf(user("kick", "The user to kick"), reason("kick", "The reason for kicking, if any")),
            allowed = { channel, mine -> inServer(channel, mine, Permission.KICK_MEMBERS) },
            run = { use ->
                act(use, Action.KICK) { id ->
                    CommandApi.request("DELETE", "/guilds/${use.guildId}/members/$id", auditReason = use.text("reason"))
                }
            },
        ),
        NewCommand(
            -12L,
            "ban",
            string("command_ban_description", "Ban user"),
            listOf(
                user("ban", "The user to ban"),
                CommandParts.option(
                    ApplicationCommandType.STRING,
                    "delete_messages",
                    string("command_ban_delete_messages_description", "How much of their recent message history to delete"),
                    choices = listOf(
                        CommandChoice("Don't Delete Any", "0"),
                        CommandChoice("Previous Hour", "3600"),
                        CommandChoice("Previous 6 Hours", "21600"),
                        CommandChoice("Previous 12 Hours", "43200"),
                        CommandChoice("Previous 24 Hours", "86400"),
                        CommandChoice("Previous 3 Days", "259200"),
                        CommandChoice("Previous 7 Days", "604800"),
                    ),
                ),
                reason("ban", "The reason for banning, if any"),
            ),
            allowed = { channel, mine -> inServer(channel, mine, Permission.BAN_MEMBERS) },
            run = { use ->
                act(use, Action.BAN) { id ->
                    val body = JSONObject().put("delete_message_seconds", use.id("delete_messages") ?: 0L)
                    CommandApi.request("PUT", "/guilds/${use.guildId}/bans/$id", body, use.text("reason"))
                }
            },
        ),
        NewCommand(
            -13L,
            "timeout",
            string("command_timeout_description", "Timeout user"),
            listOf(
                user("timeout", "The user to timeout"),
                CommandParts.option(
                    ApplicationCommandType.STRING,
                    "duration",
                    string("command_timeout_duration_description", "How long they should be timed out for"),
                    choices = listOf(
                        CommandChoice("60 secs", "60"),
                        CommandChoice("5 mins", "300"),
                        CommandChoice("10 mins", "600"),
                        CommandChoice("1 hour", "3600"),
                        CommandChoice("1 day", "86400"),
                        CommandChoice("1 week", "604800"),
                    ),
                ),
                reason("timeout", "The reason for timing them out, if any"),
            ),
            allowed = { channel, mine -> inServer(channel, mine, Permission.MODERATE_MEMBERS) },
            run = { use ->
                act(use, Action.TIMEOUT) { id ->
                    val seconds = use.id("duration") ?: throw IllegalStateException("No duration was picked.")
                    val until = ScheduleTimes.iso(ClockFactory.get().currentTimeMillis() + seconds * 1000)
                    val body = JSONObject().put("communication_disabled_until", until)
                    CommandApi.request("PATCH", "/guilds/${use.guildId}/members/$id", body, use.text("reason"))
                }
            },
        ),
    )

    private fun user(command: String, fallback: String): ApplicationCommandOption =
        CommandParts.option(ApplicationCommandType.USER, "user", string("command_${command}_user_description", fallback))

    private fun reason(command: String, fallback: String): ApplicationCommandOption =
        CommandParts.option(ApplicationCommandType.STRING, "reason", string("command_${command}_reason_description", fallback), false)

    private fun inServer(channel: Channel, mine: Long?, permission: Long) =
        channel.i() != 0L && PermissionUtils.can(permission, mine)

    /** Checks that you can do [action] to the picked user, does it with [request], and says how it went. */
    private fun act(use: CommandUse, action: Action, request: (userId: Long) -> Unit) {
        val name = action.name.lowercase()
        val id = use.id("user")
        if (id == null || !canManage(use.guildId, id, action)) {
            CommandApi.reply(
                logger,
                use.channelId,
                string("command_${name}_unable", "You do not have the appropriate permissions to $name that user."),
            )
            return
        }
        CommandApi.background(logger, { request(id) }) { error ->
            val text = if (error == null) {
                val done = string("command_${name}_confirmation", "Done: !!{user}!!")
                done.replace("!!{user}!!", nameOf(id)).replace("{duration}", use.text("duration"))
            } else {
                string("command_${name}_error", "Oops! We encountered an error when trying to $name that user.") + " ($error)"
            }
            CommandApi.reply(logger, use.channelId, text)
        }
    }

    private fun canManage(guildId: Long, userId: Long, action: Action): Boolean {
        val guilds = StoreStream.getGuilds()
        val guild = guilds.guilds[guildId] ?: return false
        val me = StoreStream.getUsers().me
        // Someone Discord hasn't loaded: the server decides.
        val them = StoreStream.getUsers().users[userId] ?: return true
        val members = guilds.members[guildId]
        val may = ManageUserContext.from(
            guild,
            me,
            them,
            members?.get(me.id)?.roles ?: emptyList(),
            members?.get(userId)?.roles ?: emptyList(),
            StoreStream.getPermissions().guildPermissions[guildId],
            guilds.roles[guildId] ?: emptyMap(),
        )
        return when (action) {
            Action.KICK -> may.canKick
            Action.BAN -> may.canBan
            Action.TIMEOUT -> may.canDisableCommunication
        }
    }

    /** The user's name, with the characters that would format it taken as they are. */
    private fun nameOf(userId: Long): String {
        val name = StoreStream.getUsers().users[userId]?.username ?: return "<@$userId>"
        return name.replace("\\", "\\\\").replace("_", "\\_").replace("*", "\\*").replace("~", "\\~").replace("`", "\\`")
    }
}
