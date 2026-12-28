package com.github.yutaplug.fixes.devicestatus

import com.aliucord.Logger
import com.discord.api.presence.ClientStatus
import com.discord.api.presence.ClientStatuses
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.GsonFields
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

/**
 * The two devices of a presence's `client_status` that 126.21 doesn't know: `embedded` (Xbox and PlayStation) and
 * `vr` (docs.discord.food, Presence). Gson's reader for it is taught both (see [GsonFields]), and they're kept here
 * by the [ClientStatuses] object they came with, which Discord's stores pass on as it is.
 *
 * Gson builds that reader once, for the first presence, so turning the fix on mid-session only takes effect after a
 * restart.
 */
internal class ConsoleStatuses(logger: Logger) {
    /** As [Devices]' status codes. */
    class Found {
        @Volatile var console = Devices.NONE

        @Volatile var vr = Devices.NONE
    }

    private val gson = Gson()

    /** Only people on a console or in VR. By identity: two people's statuses can be equal. */
    private val found = ConcurrentHashMap<Key, Found>()
    private val dropped = ReferenceQueue<ClientStatuses>()

    private val json = GsonFields(logger, { names -> names.size == 3 && names.containsAll(NAMES) }) { fields ->
        fields["embedded"] = StatusField("embedded")
        fields["vr"] = StatusField("vr")
    }

    fun start(patcher: FixPatcher) = json.start(patcher)

    fun stop() {
        json.stop()
        found.clear()
    }

    fun of(statuses: ClientStatuses): Found? = if (found.isEmpty()) null else found[Key(statuses, null)]

    /** Keeps [status] of the device called [name] for [statuses]. */
    fun keep(statuses: ClientStatuses, name: String, status: Int) {
        if (status == Devices.NONE) return
        while (true) found.remove(dropped.poll() ?: break)
        val key = Key(statuses, dropped)
        val devices = found[key] ?: Found().also { found[key] = it }
        if (name == "vr") devices.vr = status else devices.console = status
        makeDifferent(statuses)
    }

    /**
     * Discord drops a new presence that equals the last one, and doesn't compare these devices, so someone turning on
     * their console while on their computer would be missed. A device they aren't on can be null or OFFLINE, which
     * Discord reads as the same but doesn't count as equal.
     */
    private fun makeDifferent(statuses: ClientStatuses) {
        for (field in FIELDS) if (field.get(statuses) == null) field.set(statuses, ClientStatus.OFFLINE)
    }

    private class Key(statuses: ClientStatuses, queue: ReferenceQueue<ClientStatuses>?) :
        WeakReference<ClientStatuses>(statuses, queue) {
        private val hash = System.identityHashCode(statuses)

        override fun hashCode() = hash

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            val mine = get() ?: return false
            return other is Key && other.get() === mine
        }
    }

    /** Read only, never written back. */
    private inner class StatusField(private val name: String) : ReflectiveTypeAdapterFactory.a(name, false, true) {
        override fun a(reader: JsonReader, value: Any) {
            val status = when (gson.d<JsonElement>(reader, JsonElement::class.java)?.toString()) {
                "\"online\"" -> Devices.ONLINE
                "\"idle\"" -> Devices.IDLE
                "\"dnd\"" -> Devices.DND
                else -> Devices.NONE
            }
            if (value is ClientStatuses) keep(value, name, status)
        }

        override fun b(writer: JsonWriter, value: Any) {}

        override fun c(value: Any) = false
    }

    private companion object {
        val NAMES = setOf("desktop", "mobile", "web")

        val FIELDS = ClientStatuses::class.java.declaredFields
            .filter { it.type == ClientStatus::class.java }
            .onEach { it.isAccessible = true }
    }
}
