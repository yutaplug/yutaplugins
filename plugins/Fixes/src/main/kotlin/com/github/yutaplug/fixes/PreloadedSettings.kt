package com.github.yutaplug.fixes

import android.util.Base64
import com.aliucord.Http
import com.aliucord.utils.IOUtils
import org.json.JSONObject

/**
 * The account's main settings protobuf (`PreloadedUserSettings`, `/users/@me/settings-proto/1`), which Discord 126.21
 * doesn't know. Blocking: call from a background thread.
 */
internal object PreloadedSettings {
    private const val ROUTE = "/users/@me/settings-proto/1"
    private const val VERSIONS = 1
    private const val DATA_VERSION = 3

    /** The whole settings, as stored now. */
    fun get(): ProtoMessage = ProtoMessage.read(Base64.decode(request("GET", null).getString("settings"), Base64.DEFAULT))

    /**
     * Saves the sections [change] returns for the current settings (whole top-level fields: Discord replaces each
     * section it's sent, so a section must carry everything in it). If the settings changed on another device in the
     * meantime, it's done once more on top of those. Returns the settings Discord kept.
     */
    fun update(change: (ProtoMessage) -> ByteArray): ProtoMessage {
        var settings = get()
        var attempt = 0
        while (true) {
            val body = JSONObject()
                .put("settings", Base64.encodeToString(change(settings), Base64.NO_WRAP))
                .put("required_data_version", settings.child(VERSIONS)?.number(DATA_VERSION) ?: 0L)
            val response = request("PATCH", body)
            settings = ProtoMessage.read(Base64.decode(response.getString("settings"), Base64.DEFAULT))
            if (!response.optBoolean("out_of_date") || attempt++ > 0) return settings
            settings = get()
        }
    }

    private fun request(method: String, body: JSONObject?): JSONObject {
        val request = Http.Request.newDiscordRNRequest(ROUTE, method)
        try {
            request.setRequestTimeout(15_000)
            request.setHeader("Content-Type", "application/json")
            if (body == null) request.execute() else request.executeWithBody(body.toString())
            val status = request.conn.responseCode
            val stream = if (status / 100 == 2) request.conn.inputStream else request.conn.errorStream
            val text = stream?.let { IOUtils.readAsText(it) } ?: ""
            if (status / 100 != 2) {
                val message = try {
                    JSONObject(text).optString("message")
                } catch (_: Exception) {
                    ""
                }
                throw IllegalStateException(if (message.isNotEmpty()) message else "Discord answered $status")
            }
            return JSONObject(text)
        } finally {
            request.close()
        }
    }
}
