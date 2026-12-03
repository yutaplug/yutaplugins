package com.github.yutaplug.fixes.messageapps

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreApplicationInteractions
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.slashcommands.CommandIndex
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * What a message or user command is used on: a message ([CommandIndex.MESSAGE_COMMAND]) or a user
 * ([CommandIndex.USER_COMMAND]), and the channel it's used in (the interaction is sent there, and the channel decides
 * which apps can be used).
 */
internal class AppTarget(
    val commandType: Int,
    val targetId: Long,
    val channelId: Long,
    val guildId: Long,
    /** Shown under the sheet's title: the message's text, or the user's name. */
    val label: String,
) {
    /** Where the commands are looked up, as the slash command picker does for this channel. */
    fun place(): CommandIndex.Place {
        if (guildId > 0) return CommandIndex.Place.Server(guildId, channelId)
        val channel: Channel? = StoreStream.getChannels().getChannel(channelId)
        // In a bot's own DM, that bot's commands are usable too.
        val other = if (channel != null && channel.D() == DM) ChannelUtils.a(channel) else null
        val botId = if (other != null && other.isBot) other.id else 0L
        // Unknown channel: asked for its index, in case it has one.
        return CommandIndex.Place.Private(channelId, botId, hasIndex = channel == null || channel.D() != DM || botId != 0L)
    }

    private companion object {
        const val DM = 1
    }
}

/**
 * Sends a user or message command (`POST /interactions`, type APPLICATION_COMMAND, with the command's `type` and the
 * `target_id` in its data), and tells you when the app didn't answer, as newer Discord does. Each interaction is also
 * registered in Discord's own store, so an app answering with a form gets it submitted like one from a slash command.
 */
internal object AppInteraction {
    private val logger = Logger("Fixes/MessageApps")

    /** The interactions sent here that haven't succeeded or failed yet: nonce to the app's name. */
    private val waiting = ConcurrentHashMap<String, String>()

    /** Sends [command] of [app] for [target]. Blocking; returns Discord's reason when it refused, else null. */
    fun send(target: AppTarget, app: CommandIndex.App, command: JSONObject): String? {
        val nonce = newNonce()
        val data = JSONObject()
            .put("version", command.optString("version"))
            .put("id", command.optString("id"))
            // The command's real name: the index gives it in your language as `name`.
            .put("name", command.optString("name_default").let { if (it.isEmpty()) command.optString("name") else it })
            .put("type", target.commandType)
            .put("target_id", target.targetId.toString())
            .put("options", JSONArray())
            .put("attachments", JSONArray())
        val commandGuild = command.optString("guild_id")
        if (commandGuild.isNotEmpty() && commandGuild != "null") data.put("guild_id", commandGuild)

        val body = JSONObject()
            .put("type", APPLICATION_COMMAND)
            .put("application_id", app.id)
            .put("channel_id", target.channelId.toString())
            .put("data", data)
            .put("nonce", nonce)
        if (target.guildId > 0) body.put("guild_id", target.guildId.toString())
        val store = StoreStream.getInteractions()
        StoreApplicationInteractions.`access$getSessionId$p`(store)?.let { body.put("session_id", it) }

        remember(store, nonce, target)
        waiting[nonce] = app.name
        return try {
            Http.Request.newDiscordRNRequest("/interactions", "POST").use { request ->
                request.setHeader("Content-Type", "application/json")
                val response = request.executeWithBody(body.toString())
                if (response.ok()) {
                    null
                } else {
                    waiting.remove(nonce)
                    val text = try {
                        response.text()
                    } catch (_: Throwable) {
                        ""
                    }
                    logger.warn("Discord refused ${command.optString("name")}: HTTP ${response.statusCode} $text")
                    reasonOf(text) ?: "HTTP ${response.statusCode}"
                }
            }
        } catch (e: Throwable) {
            waiting.remove(nonce)
            logger.error("Couldn't send ${command.optString("name")}", e)
            e.message ?: e.javaClass.simpleName
        }
    }

    /** The gateway said an interaction succeeded: nothing more to wait for. */
    fun succeeded(nonce: String?) {
        if (nonce != null) waiting.remove(nonce)
    }

    /** The gateway said an interaction failed (the app didn't answer in time, or answered wrong). */
    fun failed(nonce: String?) {
        val app = waiting.remove(nonce ?: return) ?: return
        Utils.mainThread.post { Utils.showToast("$app didn't respond") }
    }

    /**
     * Puts the interaction where Discord's store keeps the ones it sent. Forms (modals) an app answers with are only
     * submitted for an interaction found there by nonce; the rest of the store ignores it.
     */
    private fun remember(store: StoreApplicationInteractions, nonce: String, target: AppTarget) {
        try {
            val messageId = if (target.commandType == CommandIndex.MESSAGE_COMMAND) target.targetId else null
            val guildId = if (target.guildId > 0) target.guildId else null
            val sent = StoreApplicationInteractions.SentInteraction(
                target.channelId,
                messageId,
                guildId,
                StoreApplicationInteractions.SentInteractionState.SENDING,
            )
            StoreApplicationInteractions.`access$getDispatcher$p`(store).schedule {
                store.`getSentInteractions$app_productionGoogleRelease`().put(nonce, sent)
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't register the interaction for forms: $e")
        }
    }

    private fun reasonOf(text: String): String? = try {
        val json = JSONObject(text)
        // Field errors (`errors`) are too long for a toast: Discord's summary is enough.
        json.optString("message").takeIf { it.isNotEmpty() }
    } catch (_: Throwable) {
        null
    }

    /** A snowflake for now, as Discord's own nonces are. */
    private fun newNonce(): String =
        (((System.currentTimeMillis() - DISCORD_EPOCH) shl 22) or random.nextInt(1 shl 22).toLong()).toString()

    private val random = java.util.Random()

    private const val APPLICATION_COMMAND = 2
    private const val DISCORD_EPOCH = 1420070400000L
}
