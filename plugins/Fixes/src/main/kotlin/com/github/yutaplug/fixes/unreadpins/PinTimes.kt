package com.github.yutaplug.fixes.unreadpins

import com.aliucord.Logger
import com.aliucord.api.GatewayAPI
import com.aliucord.utils.SerializedName
import com.discord.api.channel.Channel
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.GsonFields
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import java.util.concurrent.ConcurrentHashMap

/**
 * When each channel's last message was pinned, and up to when you've seen its pins. Discord sends both as
 * `last_pin_timestamp` (docs.discord.food: Channel Object, Read State Object), which 126.21 reads nowhere:
 *
 * - the channel's comes with the channel itself (Gson's channel reader is taught it, see [GsonFields]),
 *   CHANNEL_PINS_UPDATE and CHANNEL_UNREAD_UPDATE;
 * - yours comes with READY's read states and CHANNEL_PINS_ACK.
 *
 * Times are kept as plain numbers made of their digits ([digits]), which compare like the times themselves and need no
 * date parser: READY brings thousands.
 */
internal class PinTimes(private val logger: Logger, private val onChange: () -> Unit) {
    private val pinned = ConcurrentHashMap<Long, Long>()
    private val seen = ConcurrentHashMap<Long, Long>()

    /**
     * Whether READY's whole list of read states was received. A reconnect may bring only those that changed, and with
     * the rest unknown every channel with pins would look unread.
     */
    @Volatile private var complete = false

    @Volatile private var running = false

    /** A channel whose pin time came before its id, read by the same thread right after. */
    private val waitingForId = ThreadLocal<Pair<Any, Long>>()

    private val json = GsonFields(logger, { names -> names.containsAll(CHANNEL_NAMES) }) { fields ->
        val id = fields["id"]
        if (id != null && !fields.containsKey("last_pin_timestamp")) {
            fields["last_pin_timestamp"] = PinField()
            fields["id"] = IdField(id)
        }
    }

    fun start(patcher: FixPatcher) {
        running = true
        json.start(patcher)
        GatewayAPI.onEvent("READY", Ready::class.java) { ready ->
            val states = ready.readState ?: return@onEvent
            val entries = states.entries ?: return@onEvent
            if (!running) return@onEvent
            if (states.partial != true) seen.clear()
            for (state in entries) {
                if ((state.type ?: 0) == CHANNEL) keep(seen, state.id, digits(state.lastPin))
            }
            if (states.partial != true) complete = true
            onChange()
        }
        GatewayAPI.onEvent("CHANNEL_PINS_UPDATE", PinsUpdate::class.java) { update ->
            if (!running) return@onEvent
            keep(pinned, update.channelId, digits(update.lastPin))
            onChange()
        }
        GatewayAPI.onEvent("CHANNEL_UNREAD_UPDATE", UnreadUpdate::class.java) { update ->
            val channels = update.channels ?: return@onEvent
            if (!running) return@onEvent
            // The time is left out when it's not part of the update, so only new ones count.
            for (channel in channels) digits(channel.lastPin).let { if (it != 0L) pinned[channel.id] = it }
            onChange()
        }
        GatewayAPI.onEvent("CHANNEL_PINS_ACK", PinsAck::class.java) { ack ->
            if (!running) return@onEvent
            keep(seen, ack.channelId, digits(ack.timestamp))
            onChange()
        }
    }

    fun stop() {
        running = false
        json.stop()
        try {
            val listeners = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val type = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            val ours = setOf(
                Ready::class.java,
                PinsUpdate::class.java,
                UnreadUpdate::class.java,
                PinsAck::class.java,
            )
            listeners.removeAll { it != null && type.invoke(it) in ours }
        } catch (e: Throwable) {
            logger.error("Couldn't remove the gateway listeners", e)
        }
        pinned.clear()
        seen.clear()
        complete = false
    }

    fun unread(channelId: Long): Boolean {
        if (!complete) return false
        val last = pinned[channelId] ?: return false
        return last > (seen[channelId] ?: 0L)
    }

    /** Counts [channelId]'s pins as seen. Gives back what undoes it, for when Discord can't be told. */
    fun markSeen(channelId: Long): () -> Unit {
        val last = pinned[channelId] ?: return {}
        val before = seen[channelId] ?: 0L
        seen[channelId] = last
        onChange()
        return {
            if (seen[channelId] == last) {
                keep(seen, channelId, before)
                onChange()
            }
        }
    }

    private fun keep(times: MutableMap<Long, Long>, channelId: Long, time: Long) {
        if (time == 0L) times.remove(channelId) else times[channelId] = time
    }

    /**
     * `2023-02-17T09:22:28.123456+00:00` as 20230217092228123: the date and time down to milliseconds. Discord's times
     * are all UTC, and leave out the fraction when it's zero. 0 for none.
     */
    private fun digits(time: String?): Long {
        if (time == null || time.length < SECONDS_END) return 0L
        var number = 0L
        var count = 0
        var i = 0
        while (i < time.length && count < DIGITS) {
            val c = time[i]
            if (c >= '0' && c <= '9') {
                number = number * 10 + (c - '0')
                count++
            } else if (i >= SECONDS_END && c != '.') {
                break
            }
            i++
        }
        while (count++ < DIGITS) number *= 10
        return number
    }

    /** A channel's `last_pin_timestamp`: read only, nothing writes it back. */
    private inner class PinField : ReflectiveTypeAdapterFactory.a("last_pin_timestamp", false, true) {
        override fun a(reader: JsonReader, value: Any) {
            val time = if (reader.N().name == "STRING") {
                digits(reader.J())
            } else {
                reader.U()
                0L
            }
            val channel = value as? Channel ?: return
            if (channel.k() != 0L) keep(pinned, channel.k(), time) else waitingForId.set(Pair(channel, time))
        }

        override fun b(writer: JsonWriter, value: Any) {}

        override fun c(value: Any) = false
    }

    /** Discord's own `id`, which also finishes a channel whose pin time was read before it. */
    private inner class IdField(private val own: ReflectiveTypeAdapterFactory.a) :
        ReflectiveTypeAdapterFactory.a("id", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            own.a(reader, value)
            val waiting = waitingForId.get() ?: return
            waitingForId.remove()
            if (waiting.first === value) keep(pinned, (value as Channel).k(), waiting.second)
        }

        override fun b(writer: JsonWriter, value: Any) = own.b(writer, value)

        override fun c(value: Any) = own.c(value)
    }

    class Ready(@SerializedName("read_state") val readState: ReadStates? = null)

    class ReadStates(
        @SerializedName("partial") val partial: Boolean? = null,
        @SerializedName("entries") val entries: List<ReadState>? = null,
    )

    class ReadState(
        @SerializedName("id") val id: Long = 0L,
        @SerializedName("read_state_type") val type: Int? = null,
        @SerializedName("last_pin_timestamp") val lastPin: String? = null,
    )

    class PinsUpdate(
        @SerializedName("channel_id") val channelId: Long = 0L,
        @SerializedName("last_pin_timestamp") val lastPin: String? = null,
    )

    class UnreadUpdate(@SerializedName("channel_unread_updates") val channels: List<ReadState>? = null)

    class PinsAck(
        @SerializedName("channel_id") val channelId: Long = 0L,
        @SerializedName("timestamp") val timestamp: String? = null,
    )

    private companion object {
        /** The read state type of a channel's messages and pins. */
        const val CHANNEL = 0

        /** Where the seconds end in an ISO 8601 time. */
        const val SECONDS_END = 19

        /** Year to milliseconds. */
        const val DIGITS = 17

        val CHANNEL_NAMES = setOf("last_message_id", "permission_overwrites", "rate_limit_per_user", "recipient_ids")
    }
}
