package com.github.yutaplug.fixes.slashcommands

import com.aliucord.Logger
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.models.commands.Application
import com.discord.models.commands.ApplicationCommand
import com.discord.stores.StoreApplicationCommandsKt
import org.json.JSONArray
import org.json.JSONObject

import java.util.Locale

/**
 * Turns the command index's apps and commands ([CommandIndex]) into Discord 126.21's own models, as its command picker
 * and chat box use them. Used by the slash command fix and the app launcher.
 */
internal object CommandModels {
    private val logger = Logger("Fixes/SlashCommands")

    /** The commands as Discord's models, each as it is (subcommands still inside their command). */
    fun domainCommands(commands: List<JSONObject>): List<ApplicationCommand> {
        val out = ArrayList<ApplicationCommand>(commands.size)
        for (cmd in commands) {
            try {
                out.add(StoreApplicationCommandsKt.toSlashCommand(apiCommand(cmd)))
            } catch (e: Throwable) {
                logger.warn("Skipped command ${cmd.optString("name")}: $e")
            }
        }
        return out
    }

    /** The commands as the chat box picks them: one per subcommand ("name subcommand"), like Discord's picker. */
    fun pickableCommands(commands: List<JSONObject>): List<ApplicationCommand> =
        StoreApplicationCommandsKt.flattenSubCommands(domainCommands(commands))

    fun apiApp(app: CommandIndex.App, guildId: Long? = null): com.discord.api.commands.Application =
        GsonUtils.gsonRestApi.fromJson(appJson(app, guildId).toString(), com.discord.api.commands.Application::class.java)

    fun domainApp(app: CommandIndex.App, guildId: Long? = null): Application =
        StoreApplicationCommandsKt.toDomainApplication(apiApp(app, guildId))

    private fun apiCommand(cmd: JSONObject): com.discord.api.commands.ApplicationCommand =
        GsonUtils.gsonRestApi.fromJson(commandJson(cmd).toString(), com.discord.api.commands.ApplicationCommand::class.java)

    /**
     * A command as 126.21 reads it. The index gives the name in your language as `name` and the real one as
     * `name_default`; interactions must use the real one. Permissions are already applied ([CommandIndex]), and
     * their new format would break 126.21's parsing.
     */
    fun commandJson(cmd: JSONObject): JSONObject {
        val out = JSONObject()
        for (key in listOf("id", "application_id", "guild_id", "description", "version")) {
            if (cmd.has(key) && !cmd.isNull(key)) out.put(key, cmd.get(key))
        }
        out.put("name", nameOf(cmd))
        out.put("default_permissions", true)
        cmd.optJSONArray("options")?.let { out.put("options", options(it)) }
        return out
    }

    private fun options(list: JSONArray): JSONArray {
        val out = JSONArray()
        var i = 0
        while (i < list.length()) {
            val option = list.optJSONObject(i++) ?: continue
            val copy = JSONObject()
            for (key in listOf("type", "description", "required", "autocomplete", "choices", "channel_types", "min_value", "max_value")) {
                if (option.has(key) && !option.isNull(key)) copy.put(key, option.get(key))
            }
            copy.put("name", nameOf(option))
            option.optJSONArray("options")?.let { copy.put("options", options(it)) }
            out.put(copy)
        }
        return out
    }

    /**
     * An app as 126.21 reads it, named as newer Discord names it: after its bot's account ([BotLooks]), not the app
     * (126.21's picker uses a bot's `username` when it has the bot, else this name; the index leaves the bot out).
     */
    fun appJson(app: CommandIndex.App, guildId: Long? = null): JSONObject {
        val json = JSONObject()
            .put("id", app.id)
            .put("name", BotLooks.nameOf(app, guildId))
            .put("command_count", app.commands.size)
        val icon = app.json.optString("icon")
        if (icon.isNotEmpty() && icon != "null") json.put("icon", icon)
        // The bot itself, so 126.21 (which looks it up as the app's `bot`) knows its id: the index often gives only `bot_id`.
        val bot = app.json.optJSONObject("bot")?.let { JSONObject(it.toString()) }
            ?: if (app.botId > 0) JSONObject().put("id", app.botId.toString()).put("discriminator", "0000").put("bot", true) else null
        // Fill in the bot user's global avatar and discriminator from StoreUsers when the index leaves them out,
        // so the local "is thinking..." message shows the bot's avatar instead of a default Discord icon.
        if (bot != null && app.botId > 0) {
            val user = BotLooks.user(app.botId)
            val existingAvatar = bot.optString("avatar")
            if (existingAvatar.isEmpty() || existingAvatar == "null") {
                user?.avatar?.takeIf { it.isNotEmpty() }?.let { bot.put("avatar", it) }
            }
            val existingDiscrim = bot.optString("discriminator")
            if ((existingDiscrim.isEmpty() || existingDiscrim == "null" || existingDiscrim == "0000") && user != null) {
                bot.put("discriminator", String.format(Locale.ROOT, "%04d", user.discriminator))
            }
        }
        bot?.let { json.put("bot", it.put("username", BotLooks.nameOf(app, guildId))) }
        return json
    }

    /** A command's or option's real name (the index's `name` may be translated). */
    fun nameOf(cmd: JSONObject): String {
        val real = cmd.optString("name_default")
        return if (real.isNotEmpty()) real else cmd.optString("name")
    }
}
