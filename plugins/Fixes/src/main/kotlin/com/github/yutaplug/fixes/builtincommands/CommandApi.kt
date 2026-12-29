package com.github.yutaplug.fixes.builtincommands

import android.net.Uri
import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.api.message.MessageFlags
import com.discord.models.message.Message
import com.discord.stores.StoreMessages
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.utilities.message.LocalMessageCreatorsKt
import com.discord.utilities.time.ClockFactory
import org.json.JSONObject

/** The requests of the new commands that never ask for a captcha, and the replies only you can see. */
internal object CommandApi {
    private const val TIMEOUT_MS = 15_000

    private val flagsField by lazy { Message::class.java.getDeclaredField("flags").apply { isAccessible = true } }

    /** Sends a request and returns the answer's text. Blocking, and throws with Discord's reason when it's refused. */
    fun request(method: String, path: String, body: JSONObject? = null, auditReason: String = ""): String {
        Http.Request.newDiscordRNRequest(path, method).use { request ->
            request.setRequestTimeout(TIMEOUT_MS)
            if (auditReason.isNotEmpty()) request.setHeader("X-Audit-Log-Reason", Uri.encode(auditReason))
            val response = if (body == null) {
                request.execute()
            } else {
                request.setHeader("Content-Type", "application/json").executeWithBody(body.toString())
            }
            response.use {
                if (it.ok()) return if (it.statusCode == 204) "" else it.text()
                val reason = try {
                    val error = request.conn.errorStream?.bufferedReader()?.use { reader -> reader.readText() }
                    JSONObject(error ?: "").optString("message")
                } catch (_: Exception) {
                    ""
                }
                throw IllegalStateException(if (reason.isNotEmpty()) reason else "HTTP ${it.statusCode}")
            }
        }
    }

    /** Runs [work] in the background, then [done] on the main thread with what went wrong, if anything. */
    fun background(logger: Logger, work: () -> Unit, done: (error: String?) -> Unit) {
        Utils.threadPool.execute {
            val error = try {
                work()
                null
            } catch (e: Throwable) {
                logger.warn("A built-in command failed: $e")
                e.message ?: "Something went wrong."
            }
            Utils.mainThread.post { done(error) }
        }
    }

    /** Shows [text] in the channel as a message from Clyde that only you see, like newer Discord's own replies. */
    fun reply(logger: Logger, channelId: Long, text: String) {
        val store = StoreStream.getMessages()
        ChannelSelector.getInstance().dispatcher.schedule {
            try {
                val message = LocalMessageCreatorsKt.createLocalMessage(
                    text, channelId, Utils.buildClyde(null, null), null, false, false, null, null, ClockFactory.get(),
                    null, null, null, null, null, null, null, null,
                )
                flagsField.set(message, MessageFlags.EPHEMERAL)
                StoreMessages.`access$handleLocalMessageCreate`(store, message)
            } catch (e: Throwable) {
                logger.error("Couldn't show a command's reply", e)
                Utils.showToast(text)
            }
        }
    }
}
