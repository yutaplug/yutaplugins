package com.github.yutaplug.fixes.builtincommands

import android.os.Bundle
import android.text.TextUtils
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.api.commands.ApplicationCommandType.BOOLEAN
import com.discord.api.commands.ApplicationCommandType.STRING
import com.discord.api.commands.ApplicationCommandType.USER
import com.discord.api.permission.Permission
import com.discord.utilities.channel.ChannelSelector
import com.discord.utilities.permissions.PermissionUtils
import com.discord.widgets.chat.input.gifpicker.WidgetGifPickerSheet
import com.discord.widgets.chat.input.sticker.WidgetStickerPickerSheet
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.builtincommands.CommandParts.string
import org.json.JSONArray
import org.json.JSONObject

/** The new commands that send something, or change something about yourself. */
internal class ChatCommands(private val logger: Logger) {
    /** What `/gif` looks for, until the GIF picker it opened has taken it. */
    var gifSearch: String? = null

    val all: List<NewCommand> = listOf(
        NewCommand(
            -4L,
            "tts",
            string("command_tts_description", "Use text-to-speech to read the message to all members currently viewing the channel."),
            listOf(CommandParts.option(STRING, "message", string("command_tts_message_description", "Your message"))),
            allowed = { channel, mine -> channel.i() != 0L && canWrite(channel, mine) && PermissionUtils.can(Permission.SEND_TTS_MESSAGES, mine) },
            run = { use -> post(use, use.channelId, use.text("message"), true) {} },
        ),
        NewCommand(
            -7L,
            "nick",
            string("command_nick_description", "Change nickname on this server."),
            listOf(CommandParts.option(STRING, "new_nick", string("command_nick_newnick_description", "New nickname"), false)),
            allowed = { channel, mine ->
                channel.i() != 0L &&
                    (PermissionUtils.can(Permission.CHANGE_NICKNAME, mine) || PermissionUtils.can(Permission.MANAGE_NICKNAMES, mine))
            },
            run = ::changeNickname,
        ),
        NewCommand(
            -10L,
            "thread",
            string("command_thread_description", "Start new thread"),
            listOf(
                CommandParts.option(STRING, "name", string("command_thread_name_description", "Type a name for your thread")),
                CommandParts.option(
                    STRING,
                    "message",
                    string("command_thread_message_description", "Type the first message in your thread"),
                ),
            ),
            allowed = { channel, mine ->
                (channel.D() == TEXT || channel.D() == ANNOUNCEMENTS) &&
                    PermissionUtils.can(Permission.CREATE_PUBLIC_THREADS, mine) &&
                    PermissionUtils.can(Permission.READ_MESSAGE_HISTORY, mine)
            },
            run = ::startThread,
        ),
        NewCommand(
            -14L,
            "msg",
            string("command_msg_description", "Message user"),
            listOf(
                CommandParts.option(USER, "user", string("command_msg_user_description", "The user to message")),
                CommandParts.option(STRING, "message", string("command_msg_message_description", "Message to send")),
            ),
            allowed = { _, _ -> true },
            run = ::messageUser,
        ),
        NewCommand(
            -15L,
            "leave",
            string("leave_group_dm", "Leave Group"),
            listOf(CommandParts.option(BOOLEAN, "silent", "Leave without notifying other members", false)),
            allowed = { channel, _ -> channel.D() == GROUP_DM },
            run = ::leaveGroup,
        ),
        NewCommand(
            -16L,
            "gif",
            string("command_giphy_description", "Search Animated GIFs on the Web"),
            listOf(CommandParts.option(STRING, "query", string("command_giphy_query_description", "Search GIFs"))),
            allowed = ::canWrite,
            run = { use ->
                gifSearch = use.text("query")
                WidgetGifPickerSheet().show(use.screen.supportFragmentManager, "WidgetGifPickerSheet")
            },
        ),
        NewCommand(
            -17L,
            "sticker",
            "Search your stickers",
            listOf(CommandParts.option(STRING, "query", "Search for a sticker")),
            allowed = ::canWrite,
            run = { use ->
                // The picker sends what's picked, and closes, by itself.
                val picker = WidgetStickerPickerSheet()
                picker.arguments = Bundle().apply { putString("com.discord.intent.extra.EXTRA_TEXT", use.text("query")) }
                picker.show(use.screen.supportFragmentManager, "WidgetStickerPickerSheet")
            },
        ),
    )

    /** Sends [text] to [channelId]. When Discord refuses it, the reply has it again, so it isn't lost. */
    private fun post(use: CommandUse, channelId: Long, text: String, spoken: Boolean, sent: () -> Unit) {
        val body = JSONObject().put("content", text).put("tts", spoken)
        CaptchaRequests.send({ OpenActivities.front() }, logger, "/channels/$channelId/messages", "POST", body) { _, error ->
            if (error == null) sent() else notSent(use, error, text)
        }
    }

    private fun notSent(use: CommandUse, error: String, text: String) =
        CommandApi.reply(logger, use.channelId, "Your message wasn't sent: $error\n\n$text")

    private fun changeNickname(use: CommandUse) {
        val nickname = use.text("new_nick")
        val body = JSONObject().put("nick", if (nickname.isEmpty()) JSONObject.NULL else nickname)
        CaptchaRequests.send({ OpenActivities.front() }, logger, "/guilds/${use.guildId}/members/@me", "PATCH", body) { _, error ->
            val text = when {
                error != null ->
                    string("command_nick_failure", "Your nickname could not be changed on this server.") + " ($error)"
                nickname.isEmpty() -> string("command_nick_reset", "Your nickname on this server has been reset.")
                else ->
                    string("command_nick_success", "Your nickname on this server has been changed to **{nick}**.")
                        .replace("{nick}", nickname)
            }
            CommandApi.reply(logger, use.channelId, text)
        }
    }

    private fun startThread(use: CommandUse) {
        val text = use.text("message")
        val body = JSONObject()
            .put("name", TextUtils.substring(use.text("name"), 0, Math.min(use.text("name").length, MAX_THREAD_NAME)))
            .put("type", if (use.channel.D() == ANNOUNCEMENTS) ANNOUNCEMENT_THREAD else PUBLIC_THREAD)
            .put("auto_archive_duration", use.channel.f() ?: THREE_DAYS)
            .put("location", "Slash Command")
        CaptchaRequests.send({ OpenActivities.front() }, logger, "/channels/${use.channelId}/threads", "POST", body) { response, error ->
            val threadId = idIn(response)
            if (threadId == null) {
                notSent(use, error ?: "The thread couldn't be made.", text)
                return@send
            }
            post(use, threadId, text, false) { ChannelSelector.getInstance().findAndSetThread(Utils.appContext, threadId) }
        }
    }

    private fun messageUser(use: CommandUse) {
        val text = use.text("message")
        val failed = string("command_msg_error", "Oops! We encountered an error when trying to message that user.")
        val userId = use.id("user")
        if (userId == null) {
            CommandApi.reply(logger, use.channelId, failed)
            return
        }
        val body = JSONObject().put("recipients", JSONArray().put(userId.toString()))
        CaptchaRequests.send({ OpenActivities.front() }, logger, "/users/@me/channels", "POST", body) { response, error ->
            val dm = idIn(response)
            if (dm == null) {
                CommandApi.reply(logger, use.channelId, failed + (if (error == null) "" else " ($error)") + "\n\n$text")
                return@send
            }
            post(use, dm, text, false) { ChannelSelector.getInstance().findAndSetDirectMessage(Utils.appContext, userId) }
        }
    }

    private fun leaveGroup(use: CommandUse) {
        val silent = use.text("silent").equals("true", ignoreCase = true)
        val group = ChannelUtils.d(use.channel, use.screen, false)
        val dialog = ConfirmDialog()
        dialog.setTitle(string("leave_group_dm", "Leave Group"))
            .setDescription("Are you sure you want to leave $group? You won't be able to rejoin this group unless you are re-invited.")
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                CommandApi.background(logger, { CommandApi.request("DELETE", "/channels/${use.channelId}?silent=$silent") }) { error ->
                    if (error != null) Utils.showToast("Couldn't leave the group: $error")
                }
            }
        dialog.show(use.screen.supportFragmentManager, "FixesLeaveGroup")
    }

    private fun idIn(response: String?): Long? = try {
        response?.let { JSONObject(it).optString("id").toLongOrNull() }
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val TEXT = 0
        private const val GROUP_DM = 3
        private const val ANNOUNCEMENTS = 5
        private const val ANNOUNCEMENT_THREAD = 10
        private const val PUBLIC_THREAD = 11
        private const val THREE_DAYS = 4320
        private const val MAX_THREAD_NAME = 100

        fun canWrite(channel: Channel, mine: Long?): Boolean = if (ChannelUtils.H(channel)) {
            PermissionUtils.can(Permission.SEND_MESSAGES_IN_THREADS, mine)
        } else {
            PermissionUtils.INSTANCE.hasAccessWrite(channel, mine)
        }
    }
}
