package com.github.yutaplug.fixes.superreactions

import com.aliucord.Logger
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.GsonFields
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import java.io.StringReader
import java.lang.reflect.Field
import java.util.IdentityHashMap

/**
 * Reads what 126.21's JSON classes drop about super reactions (through [GsonFields], never by hooking Gson's reads):
 * - a message's `reactions` (`count_details.burst`, `me_burst`, `burst_colors`), into [BurstCounts];
 * - a reaction event's `type` (1 is a super reaction) and `burst_colors`, remembered for that event object until the
 *   stores have handled it ([eventOf]).
 */
internal class BurstJson(logger: Logger) {
    private val gson = Gson()

    /** Messages whose `reactions` came before their `id` (per thread: Gson reads one message at a time per thread). */
    private val waiting = object : ThreadLocal<IdentityHashMap<Any, String>>() {
        override fun initialValue() = IdentityHashMap<Any, String>()
    }

    /** Super reaction events being handled, by identity (the event objects compare by content). */
    private val events = ArrayList<Pair<Any, BurstEvent>>()

    private val messages = GsonFields(logger, { names ->
        names.contains("reactions") && names.contains("mention_everyone") && names.contains("id")
    }) { fields ->
        val reactions = fields["reactions"]
        val id = fields["id"]
        if (reactions != null && id != null) {
            fields["reactions"] = ReactionsField(reactions)
            fields["id"] = IdField(id)
        }
    }

    private val reactionEvents = GsonFields(logger, { names ->
        names.size == 4 && names.contains("user_id") && names.contains("message_id") && names.contains("channel_id") &&
            names.contains("emoji")
    }) { fields ->
        fields["type"] = EventField("type")
        fields["burst_colors"] = EventField("burst_colors")
    }

    fun start(patcher: FixPatcher) {
        messages.start(patcher)
        reactionEvents.start(patcher)
    }

    fun stop() {
        messages.stop()
        reactionEvents.stop()
        synchronized(events) { events.clear() }
    }

    /** The super reaction details of a reaction event, or null for a normal reaction. */
    fun eventOf(update: Any): BurstEvent? = synchronized(events) {
        events.firstOrNull { it.first === update }?.second?.takeIf { it.burst }
    }

    /** Forgets an event once every store has handled it. */
    fun done(update: Any) {
        synchronized(events) { events.removeAll { it.first === update } }
    }

    private fun raw(reader: JsonReader): String = gson.d<JsonElement>(reader, JsonElement::class.java)?.toString() ?: "null"

    /** Reads the reactions as 126.21 does, from a copy of their JSON, and keeps their super reaction counts. */
    private inner class ReactionsField(private val own: ReflectiveTypeAdapterFactory.a) :
        ReflectiveTypeAdapterFactory.a("reactions", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            val json = raw(reader)
            own.a(JsonReader(StringReader(json)), value)
            if (!json.startsWith("[")) return
            val id = messageId(value)
            if (id != 0L) BurstCounts.readMessage(id, json) else waiting.get()!![value] = json
        }

        override fun b(writer: JsonWriter, value: Any) = own.b(writer, value)

        override fun c(value: Any) = own.c(value)
    }

    /** A message's id: settles reactions read before it. */
    private inner class IdField(private val own: ReflectiveTypeAdapterFactory.a) :
        ReflectiveTypeAdapterFactory.a("id", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            own.a(reader, value)
            val json = waiting.get()!!.remove(value) ?: return
            val id = messageId(value)
            if (id != 0L) BurstCounts.readMessage(id, json)
        }

        override fun b(writer: JsonWriter, value: Any) = own.b(writer, value)

        override fun c(value: Any) = own.c(value)
    }

    /** A reaction event's `type` or `burst_colors`. Never written: events aren't sent back. */
    private inner class EventField(private val name: String) : ReflectiveTypeAdapterFactory.a(name, false, true) {
        override fun a(reader: JsonReader, value: Any) {
            val json = raw(reader)
            if (json == "null") return
            synchronized(events) {
                // Normal reactions (type 0) aren't remembered.
                if (name == "type" && json.trim() != "1" && events.none { it.first === value }) return
                val event = events.firstOrNull { it.first === value }?.second
                    ?: BurstEvent().also {
                        events.add(value to it)
                        // Events that never reached the stores (a channel not loaded, a store not running) are dropped.
                        while (events.size > MAX_EVENTS) events.removeAt(0)
                    }
                if (name == "type") {
                    event.burst = json.trim() == "1"
                } else {
                    event.colors = try {
                        BurstCounts.colors(org.json.JSONArray(json))
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
        }

        override fun b(writer: JsonWriter, value: Any) {}

        override fun c(value: Any) = false
    }

    private fun messageId(message: Any): Long = try {
        idField(message.javaClass).getLong(message)
    } catch (_: Throwable) {
        0L
    }

    private var idFieldCache: Field? = null

    private fun idField(type: Class<*>): Field =
        idFieldCache?.takeIf { it.declaringClass == type }
            ?: type.getDeclaredField("id").apply { isAccessible = true }.also { idFieldCache = it }

    private companion object {
        const val MAX_EVENTS = 64
    }
}

/** A super reaction event's details. */
internal class BurstEvent {
    @Volatile var burst = false

    @Volatile var colors: IntArray? = null
}
