package com.github.yutaplug.fixes.slowmodequeue

import org.json.JSONArray
import org.json.JSONObject

/** A text message that waits for its channel's slowmode to end. */
internal class WaitingMessage(
    val account: Long,
    val channelId: Long,
    var text: String,
    /** The people it mentions, for Discord to show their names in it while it's being sent. */
    val mentions: List<Long>,
    val reply: Reply?,
) {
    class Reply(val server: Long, val channelId: Long, val messageId: Long, val ping: Boolean)

    /** How many times Discord refused it because the slowmode hadn't ended after all. */
    var refusals = 0
}

/**
 * The messages that wait for a slowmode, in the order they were written, and when each channel takes the next one. Has
 * no clock or timer of its own, and is only used on the main thread.
 *
 * A channel is held when its message couldn't go out around the time it should have, like when the app was closed: the
 * conversation may have moved on, so its messages then wait until you send them yourself.
 */
internal class WaitingMessages {
    private val messages = ArrayList<WaitingMessage>()

    /** When each channel's slowmode ends. */
    private val opens = HashMap<Long, Long>()

    private val held = HashSet<Long>()

    val isEmpty: Boolean get() = messages.isEmpty()

    fun of(account: Long): List<WaitingMessage> = messages.filter { it.account == account }

    fun count(account: Long, channelId: Long): Int = messages.count { it.account == account && it.channelId == channelId }

    fun has(message: WaitingMessage) = messages.contains(message)

    fun isHeld(channelId: Long) = held.contains(channelId)

    /** Adds [message], whose channel's slowmode ends at [opensAt]. */
    fun add(message: WaitingMessage, opensAt: Long) {
        if (messages.none { it.channelId == message.channelId }) opens.remove(message.channelId)
        messages.add(message)
        waitUntil(message.channelId, opensAt)
    }

    /** Puts one that was refused back before the others. */
    fun putBack(message: WaitingMessage, opensAt: Long) {
        messages.add(0, message)
        opens[message.channelId] = opensAt
    }

    fun remove(message: WaitingMessage) {
        messages.remove(message)
        forgetIfEmpty(message.channelId)
    }

    /** Takes [channelId]'s next message out to send it. */
    fun take(account: Long, channelId: Long): WaitingMessage? {
        val next = messages.firstOrNull { it.account == account && it.channelId == channelId } ?: return null
        messages.remove(next)
        return next
    }

    /** Called once a message was sent or failed: the next one waits until [opensAt]. */
    fun sent(channelId: Long, opensAt: Long) {
        opens[channelId] = opensAt
        forgetIfEmpty(channelId)
    }

    /** The slowmode turned out to end later. */
    fun waitUntil(channelId: Long, opensAt: Long) {
        if (opensAt > (opens[channelId] ?: 0L)) opens[channelId] = opensAt
    }

    fun hold(channelId: Long) {
        if (messages.any { it.channelId == channelId }) held.add(channelId)
    }

    /** Lets a held channel's messages go out again, from [now] on. */
    fun release(channelId: Long, now: Long) {
        held.remove(channelId)
        waitUntil(channelId, now)
    }

    /** The channels with a message of [account] that isn't held. */
    fun waitingChannels(account: Long): Set<Long> {
        val channels = LinkedHashSet<Long>()
        for (message in messages) if (message.account == account && message.channelId !in held) channels.add(message.channelId)
        return channels
    }

    /** When [channelId]'s next message may be sent: a bit after its slowmode, as Discord's clock isn't the phone's. */
    fun sendsAt(channelId: Long): Long = (opens[channelId] ?: 0L) + MARGIN_MS

    fun isLate(channelId: Long, now: Long): Boolean = now - sendsAt(channelId) > LATE_MS

    private fun forgetIfEmpty(channelId: Long) {
        if (messages.any { it.channelId == channelId }) return
        opens.remove(channelId)
        held.remove(channelId)
    }

    fun save(): String {
        val list = JSONArray()
        for (message in messages) {
            val entry = JSONObject()
                .put("account", message.account)
                .put("channel", message.channelId)
                .put("text", message.text)
                .put("mentions", JSONArray(message.mentions))
            message.reply?.let {
                entry.put(
                    "reply",
                    JSONObject().put("server", it.server).put("channel", it.channelId).put("message", it.messageId).put("ping", it.ping),
                )
            }
            list.put(entry)
        }
        val times = JSONObject()
        for ((channel, time) in opens) times.put(channel.toString(), time)
        return JSONObject().put("messages", list).put("opens", times).put("held", JSONArray(held.toList())).toString()
    }

    /** Adds what [save] made. Throws when [saved] is damaged, before anything is added. */
    fun load(saved: String) {
        val all = JSONObject(saved)
        val list = all.getJSONArray("messages")
        val found = ArrayList<WaitingMessage>(list.length())
        var i = 0
        while (i < list.length()) found.add(read(list.getJSONObject(i++)))
        val times = all.getJSONObject("opens")
        val ends = HashMap<Long, Long>()
        for (channel in times.keys()) ends[channel.toLong()] = times.getLong(channel)
        val stopped = longs(all.getJSONArray("held"))

        messages.addAll(found)
        opens.putAll(ends)
        held.addAll(stopped)
    }

    private fun read(entry: JSONObject): WaitingMessage {
        val reply = entry.optJSONObject("reply")?.let {
            WaitingMessage.Reply(it.getLong("server"), it.getLong("channel"), it.getLong("message"), it.getBoolean("ping"))
        }
        return WaitingMessage(
            entry.getLong("account"),
            entry.getLong("channel"),
            entry.getString("text"),
            longs(entry.getJSONArray("mentions")),
            reply,
        )
    }

    private fun longs(list: JSONArray): List<Long> {
        val found = ArrayList<Long>(list.length())
        var i = 0
        while (i < list.length()) found.add(list.getLong(i++))
        return found
    }

    companion object {
        const val MARGIN_MS = 1000L

        /** How late a message may still go out by itself. */
        const val LATE_MS = 5 * 60_000L
    }
}
