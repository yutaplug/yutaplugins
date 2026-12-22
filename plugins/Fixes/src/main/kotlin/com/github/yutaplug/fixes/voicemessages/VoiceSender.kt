package com.github.yutaplug.fixes.voicemessages

import android.util.Base64
import com.aliucord.Http
import com.discord.api.message.MessageReference
import com.discord.stores.StorePendingReplies
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.unreadchat.SentPlace
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sends a voice message the way official clients do: the file goes straight to Discord's cloud storage
 * (`POST /channels/{id}/attachments`, then a PUT to the URL it gives), then the message refers to it, with the
 * IS_VOICE_MESSAGE flag and the attachment's duration and waveform. Replies to the message being replied to, if any.
 */
internal object VoiceSender {
    private const val IS_VOICE_MESSAGE = 1 shl 13

    /** Blocking; throws [VoiceError] with Discord's reason. */
    fun send(channelId: Long, clip: VoiceClip) {
        val size = clip.file.length()
        if (!clip.file.exists()) throw VoiceError("The voice message's file was deleted before it could be sent")
        if (size <= 0L) throw VoiceError("The voice message's file came out empty")
        val slot = discord(
            "/channels/$channelId/attachments",
            JSONObject().put(
                "files",
                JSONArray().put(JSONObject().put("id", "0").put("filename", clip.fileName).put("file_size", size)),
            ),
        ).optJSONArray("attachments")?.optJSONObject(0) ?: throw VoiceError("Discord didn't accept the upload")
        val uploadUrl = slot.optString("upload_url").takeIf { it.isNotEmpty() } ?: throw VoiceError("Discord didn't accept the upload")
        val uploaded = slot.optString("upload_filename")

        upload(uploadUrl, clip)

        val attachment = JSONObject()
            .put("id", "0")
            .put("filename", clip.fileName)
            .put("uploaded_filename", uploaded)
            .put("duration_secs", clip.seconds)
            .put("waveform", Base64.encodeToString(clip.waveform, Base64.NO_WRAP))
        // No content at all, like official clients: a voice message can't have any (docs.discord.food).
        val message = JSONObject()
            .put("flags", IS_VOICE_MESSAGE)
            .put("nonce", nonce().toString())
            .put("attachments", JSONArray().put(attachment))

        // Only StoreStream's Companion has it, and from Kotlin that name means the nested class: read the field.
        val companion = StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion
        val replies = companion.pendingReplies
        val reply: StorePendingReplies.PendingReply? = replies.getPendingReply(channelId)
        val reference: MessageReference? = reply?.messageReference
        val repliedId: Long? = reference?.c()
        if (reply != null && reference != null && repliedId != null) {
            // 126.21's MessageReference getters: a() is the channel, b() the server, c() the message.
            val json = JSONObject()
                .put("channel_id", (reference.a() ?: channelId).toString())
                .put("message_id", repliedId.toString())
            val guildId: Long? = reference.b()
            if (guildId != null) json.put("guild_id", guildId.toString())
            message.put("message_reference", json)
            message.put(
                "allowed_mentions",
                JSONObject()
                    .put("parse", JSONArray().put("users").put("roles").put("everyone"))
                    .put("replied_user", reply.shouldMention),
            )
        }

        discord("/channels/$channelId/messages", message)
        SentPlace.sent(channelId)
        if (repliedId != null) replies.onDeletePendingReply(channelId)
    }

    /**
     * The reasons in Discord's `errors` object as "field.path: message": it nests by field name or index, down to an
     * `_errors` list of `{code, message}`.
     */
    private fun reasons(errors: JSONObject, path: String): List<String> {
        val out = ArrayList<String>()
        val keys = errors.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key == "_errors") {
                val list = errors.optJSONArray(key) ?: continue
                var i = 0
                while (i < list.length()) {
                    val reason = list.optJSONObject(i++) ?: continue
                    out.add((if (path.isEmpty()) "" else "$path: ") + reason.optString("message", reason.optString("code")))
                }
            } else {
                val child = errors.optJSONObject(key) ?: continue
                out.addAll(reasons(child, if (path.isEmpty()) key else "$path.$key"))
            }
        }
        return out
    }

    /** A message nonce, made like a snowflake from the current time. */
    private fun nonce(): Long = (System.currentTimeMillis() - 1_420_070_400_000L) shl 22

    private fun upload(url: String, clip: VoiceClip) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Content-Type", clip.mime)
            connection.setFixedLengthStreamingMode(clip.file.length())
            connection.outputStream.use { out -> clip.file.inputStream().use { it.copyTo(out, 64 * 1024) } }
            val status = connection.responseCode
            if (status / 100 != 2) throw VoiceError("The upload failed (HTTP $status)")
        } finally {
            connection.disconnect()
        }
    }

    /** A JSON POST to Discord's API; Discord's own error message is thrown on failure. Forms' uploads use it too. */
    fun discord(path: String, body: JSONObject): JSONObject {
        Http.Request.newDiscordRNRequest(path, "POST").use { request ->
            request.setRequestTimeout(30_000)
            val response = request.setHeader("Content-Type", "application/json").executeWithBody(body.toString())
            response.use {
                if (it.ok()) {
                    val text = if (it.statusCode == 204) "" else it.text()
                    return if (text.trim().isEmpty()) JSONObject() else JSONObject(text)
                }
                val error = try {
                    request.conn.errorStream?.bufferedReader()?.use { reader -> reader.readText() }
                } catch (_: Throwable) {
                    null
                }
                val message = try {
                    val json = JSONObject(error ?: "")
                    val summary = json.optString("message").takeIf { text -> text.isNotEmpty() }
                    // "Invalid Form Body" alone doesn't say what's wrong: Discord lists each field's reason in errors.
                    val details = json.optJSONObject("errors")?.let { reasons(it, "") }.orEmpty()
                    if (summary != null && details.isNotEmpty()) "$summary (${details.joinToString("; ")})" else summary
                } catch (_: Throwable) {
                    null
                }
                throw VoiceError(message ?: "Discord answered HTTP ${it.statusCode}")
            }
        }
    }
}
