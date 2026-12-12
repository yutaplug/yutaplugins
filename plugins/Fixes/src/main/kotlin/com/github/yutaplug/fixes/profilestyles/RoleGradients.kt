package com.github.yutaplug.fixes.profilestyles

import com.aliucord.Logger
import com.discord.api.role.GuildRole
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.GsonFields
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import org.json.JSONObject
import java.util.Collections

/**
 * Role gradients: a role's `colors` (`primary_color`, `secondary_color`, `tertiary_color`; docs.discord.food, Role
 * Colors), which 126.21's role class doesn't have. Gson's role reader is taught the field (see [GsonFields]), and
 * the gradients are kept here by role id; roles with one color aren't kept, Discord's own color covers them.
 *
 * Gson builds the role reader once, the first time it reads a role, so turning this on mid-session only takes
 * effect after Discord reconnects (the roles come again with each server).
 */
internal object RoleGradients {
    private val gson = Gson()
    private var json: GsonFields? = null

    private val byRole: MutableMap<Long, NameLook> = Collections.synchronizedMap(
        object : LinkedHashMap<Long, NameLook>(64, 0.75f, false) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, NameLook>?) = size > MAX_ROLES
        },
    )

    /** A role read before its id: its colors wait for the id, read by the same thread right after. */
    private val waitingForId = ThreadLocal<Pair<Any, NameLook?>>()

    fun start(patcher: FixPatcher, logger: Logger) {
        val fields = GsonFields(logger, { names -> names.containsAll(ROLE_NAMES) }) { fields ->
            fields["colors"] = ColorsField()
            fields["id"]?.let { fields["id"] = IdField(it) }
        }
        fields.start(patcher)
        json = fields
    }

    fun stop() {
        json?.stop()
        json = null
        byRole.clear()
    }

    fun any() = byRole.isNotEmpty()

    fun look(roleId: Long): NameLook? = byRole[roleId]

    private fun keep(roleId: Long, look: NameLook?) {
        if (look == null) byRole.remove(roleId) else byRole[roleId] = look
    }

    private fun parse(raw: String): NameLook? {
        val colors = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return null
        }
        val stops = ArrayList<Int>(3)
        for (key in COLOR_KEYS) {
            if (colors.isNull(key) || !colors.has(key)) continue
            stops.add(colors.optInt(key) or OPAQUE)
        }
        if (stops.size < 2) return null
        return NameLook(0, NameLook.ROLE, stops.toIntArray())
    }

    /** `colors`: read only, never written back (Discord's cache gets the roles again when it connects). */
    private class ColorsField : ReflectiveTypeAdapterFactory.a("colors", false, true) {
        override fun a(reader: JsonReader, value: Any) {
            val raw = gson.d<JsonElement>(reader, JsonElement::class.java)?.toString() ?: return
            val role = value as? GuildRole ?: return
            val look = if (raw == "null") null else parse(raw)
            if (role.id != 0L) keep(role.id, look) else waitingForId.set(Pair(role, look))
        }

        override fun b(writer: JsonWriter, value: Any) {}

        override fun c(value: Any) = false
    }

    /** Discord's own `id` field, which also gives the colors read before it their role. */
    private class IdField(private val own: ReflectiveTypeAdapterFactory.a) :
        ReflectiveTypeAdapterFactory.a("id", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            own.a(reader, value)
            val waiting = waitingForId.get() ?: return
            if (waiting.first !== value) return
            waitingForId.remove()
            keep((value as GuildRole).id, waiting.second)
        }

        override fun b(writer: JsonWriter, value: Any) = own.b(writer, value)

        override fun c(value: Any) = own.c(value)
    }

    // `managed` tells the role from 126.21's role edit request body (RestAPIParams.Role), which Enhanced role colors
    // gives a `colors` field of its own to write.
    private val ROLE_NAMES = setOf("color", "hoist", "managed", "mentionable", "permissions", "position")
    private val COLOR_KEYS = arrayOf("primary_color", "secondary_color", "tertiary_color")
    private const val MAX_ROLES = 20_000
    private const val OPAQUE = -0x1000000
}
