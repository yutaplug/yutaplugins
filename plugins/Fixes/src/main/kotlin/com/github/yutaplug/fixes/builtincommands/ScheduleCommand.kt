package com.github.yutaplug.fixes.builtincommands

import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.discord.api.commands.ApplicationCommandType
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.OpenActivities
import org.json.JSONArray
import org.json.JSONObject

/** `/schedule`: asks when, and leaves the message with Discord, which sends it by itself. */
internal class ScheduleCommand(private val logger: Logger) {
    val command = NewCommand(
        -19L,
        "schedule",
        "Schedule a message to send later",
        listOf(CommandParts.option(ApplicationCommandType.STRING, "message", "The message to send")),
        // The text stays in the chat box until a time is picked.
        clearsLater = true,
        allowed = ChatCommands::canWrite,
        run = { use ->
            ScheduleTimes.pick(use.screen, null) { time ->
                use.clear()
                schedule(use, time)
            }
        },
    )

    private fun schedule(use: CommandUse, time: Long) {
        val typed = use.text("message")
        // Newer Discord sends a message starting like this without a notification.
        val silent = typed.startsWith(SILENT)
        val body = JSONObject()
            .put("channel_id", use.channelId.toString())
            .put("content", if (silent) typed.substring(SILENT.length).trim() else typed)
            .put("scheduled_timestamp", ScheduleTimes.iso(time))
            .put("flags", if (silent) SUPPRESS_NOTIFICATIONS else 0)
            .put("attachments", JSONArray())
        var full = false
        CaptchaRequests.send(
            { OpenActivities.front() },
            logger,
            "/users/@me/scheduled-messages",
            "POST",
            body,
            explainCode = { code ->
                if (code == TOO_MANY) full = true
                null
            },
        ) { _, error ->
            if (error == null) {
                CommandApi.reply(
                    logger,
                    use.channelId,
                    "Message scheduled for ${ScheduleTimes.describe(time)}. You can change or cancel it in Fixes' settings, " +
                        "in the options of Newer built-in commands.",
                )
            } else {
                CommandApi.reply(logger, use.channelId, "Failed to schedule message. $error\n\n$typed")
                if (full) offerList(use)
            }
        }
    }

    private fun offerList(use: CommandUse) {
        val screen = use.screen
        if (screen.isFinishing || screen.supportFragmentManager.isStateSaved) return
        val dialog = ConfirmDialog()
        dialog.setTitle("Oops! Limit reached.")
            .setDescription("You can't have more scheduled messages. Do you want to see them, to cancel one?")
            .setOnOkListener {
                dialog.dismiss()
                Utils.openPageWithProxy(screen, ScheduledMessagesPage())
            }
        dialog.show(screen.supportFragmentManager, "FixesScheduleLimit")
    }

    private companion object {
        const val SILENT = "@silent "
        const val SUPPRESS_NOTIFICATIONS = 1 shl 12
        const val TOO_MANY = 640003
    }
}
