package com.github.yutaplug.fixes.profilepickers

import com.aliucord.Http
import com.aliucord.Logger
import com.discord.api.guild.Guild
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.GsonFields
import com.github.yutaplug.fixes.parsedExtras
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import org.json.JSONObject
import com.discord.models.guild.Guild as Server

/**
 * Your servers' tags. Discord only sends a server's tag (`profile`: `tag` and `badge`) with the server itself, when it
 * connects, and 126.21 doesn't read it. So Gson's server reader is taught that field ([GsonFields]), and the tags are
 * kept here by server id. Servers read before the fix was turned on are asked for one by one instead ([load]).
 */
internal object ServerTags {
    private val gson = Gson()
    private var json: GsonFields? = null

    /** By server id. Invites and Server discovery read servers too, so only the last ones are kept. */
    private val known = parsedExtras<Long, ServerTag>(1000)

    /** A tag read before its server's id, which the same thread reads right after. */
    private val waitingForId = ThreadLocal<Pair<Any, JSONObject?>>()

    fun start(patcher: FixPatcher, logger: Logger) {
        val fields = GsonFields(logger, { names -> names.containsAll(SERVER_NAMES) }) { fields ->
            val id = fields["id"] ?: return@GsonFields
            fields["profile"] = ProfileField()
            fields["id"] = IdField(id)
        }
        fields.start(patcher)
        json = fields
    }

    fun stop() {
        json?.stop()
        json = null
        known.clear()
    }

    /** A server's tag, or null when it isn't known here. */
    fun of(serverId: Long): ServerTag? = known[serverId]

    /** Your servers that can have a tag, in your list's order. */
    fun servers(): List<Server> = StoreStream.getGuildsSorted().orderedGuilds.values.filter { server ->
        val tag = known[server.id]
        // The feature isn't one of 126.21's own; Aliucord's installer adds it.
        if (tag != null) tag.text != null else server.features.any { (it as Any?).toString() == "GUILD_TAGS" }
    }

    /** Asks Discord for a server's tag; not on the main thread. Throws when that fails. */
    fun load(serverId: Long): ServerTag {
        val profile = JSONObject(
            Http.Request.newDiscordRNRequest("/guilds/$serverId/profile", "GET").use { it.setRequestTimeout(15_000).execute().text() },
        )
        return ServerTag(serverId, profile.text("tag"), profile.text("badge_hash") ?: profile.text("badge")).also { known[serverId] = it }
    }

    private fun keep(serverId: Long, profile: JSONObject?) {
        known[serverId] = ServerTag(serverId, profile?.text("tag"), profile?.text("badge"))
    }

    /** `profile`: read only, never written back. */
    private class ProfileField : ReflectiveTypeAdapterFactory.a("profile", false, true) {
        override fun a(reader: JsonReader, value: Any) {
            val raw = gson.d<JsonElement>(reader, JsonElement::class.java)?.toString()
            val server = value as? Guild ?: return
            val profile = try {
                if (raw == null || raw == "null") null else JSONObject(raw)
            } catch (_: Exception) {
                null
            }
            if (server.r() != 0L) keep(server.r(), profile) else waitingForId.set(Pair(server, profile))
        }

        override fun b(writer: JsonWriter, value: Any) {}

        override fun c(value: Any) = false
    }

    /** Discord's own `id` field, which also gives a tag read before it its server. */
    private class IdField(private val own: ReflectiveTypeAdapterFactory.a) : ReflectiveTypeAdapterFactory.a("id", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            own.a(reader, value)
            val waiting = waitingForId.get() ?: return
            waitingForId.remove()
            if (waiting.first === value) keep((value as Guild).r(), waiting.second)
        }

        override fun b(writer: JsonWriter, value: Any) = own.b(writer, value)

        override fun c(value: Any) = own.c(value)
    }

    /** Names only a server's JSON has together. */
    private val SERVER_NAMES = setOf("afk_timeout", "explicit_content_filter", "mfa_level", "premium_tier", "system_channel_flags", "features")
}
