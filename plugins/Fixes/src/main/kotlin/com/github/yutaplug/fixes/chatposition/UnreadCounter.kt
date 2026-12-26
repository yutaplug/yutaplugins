package com.github.yutaplug.fixes.chatposition

import android.util.JsonReader
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.stores.StoreStream
import com.discord.widgets.status.WidgetChatStatus
import com.github.yutaplug.fixes.Fix
import rx.Observable
import rx.Subscription
import rx.functions.Func2
import rx.subjects.BehaviorSubject

/**
 * The bar above the chat counts the new messages among the loaded ones, so it stops at "50+", or "25+" after a jump.
 * When it does, the messages after the last one read are asked for here, [PAGE] at a time, only to be counted.
 * Discord's search could give the count at once, but says itself that it may be wrong.
 *
 * The pages come a second apart, since the chat's own messages share their rate limit, and stop at [MOST]. The bar
 * shows what's counted so far ("300+") until the last one. Then it follows what's sent and deleted.
 */
internal class UnreadCounter(private val fix: Fix) {
    private class Count(val channelId: Long, val readId: Long, val before: Int) {
        val tally = UnreadTally(readId)
        var failures = 0
        var sent: Subscription? = null
        var deleted: Subscription? = null

        /** What to show: while counting again, not less than [before]. */
        val shown: Int get() = if (tally.isComplete) tally.count else Math.max(tally.count, before)

        fun stop() {
            sent?.unsubscribe()
            deleted?.unsubscribe()
        }
    }

    private class Page(val size: Int, val newest: Long)

    /** The part that keeps the number right while an older part of the chat is loaded, on or not. */
    val kept = KeptUnreadCount(fix.patcher.api) { showSoon() }

    @Volatile private var isOn = false

    /** The open channel's count. Everything about it is guarded by this object's lock. */
    private var current: Count? = null

    /** Makes the bar show the count again. Only told on the main thread. */
    private val changes = BehaviorSubject.l0(true)
    private var changePending = false
    private val change = Runnable {
        synchronized(this) { changePending = false }
        changes.onNext(true)
    }

    private var connection: Subscription? = null

    fun start(on: Boolean) {
        isOn = on
        // Runs once each time the chat's screen comes back.
        fix.patcher.patch(
            Class.forName("com.discord.widgets.status.WidgetChatStatus\$Model\$Companion").getDeclaredMethod("get"),
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val models = call.result as? Observable<WidgetChatStatus.Model> ?: return@Hook
                call.result = Observable.j(
                    models,
                    changes,
                    Func2<WidgetChatStatus.Model, Boolean, WidgetChatStatus.Model> { model, _ -> counted(model) },
                ).r()
            },
        )
        connection = StoreStream.getGatewaySocket().connectionReady.subscribe {
            // What was sent and deleted while there was no connection is unknown.
            if (this == true) countAgain()
        }
    }

    fun turn(on: Boolean) {
        isOn = on
        if (!on) drop()
        showSoon()
    }

    fun stop() {
        connection?.unsubscribe()
        connection = null
        turn(false)
    }

    /** What the bar shows instead of what Discord [says]. Starts counting when it doesn't know how many there are. */
    private fun counted(says: WidgetChatStatus.Model): WidgetChatStatus.Model {
        // Before taking the lock: it has a lock of its own, and calls this with that held.
        val model = kept.corrected(says)
        if (!isOn) return model
        if (!model.unreadVisible) {
            drop()
            return model
        }
        // Never read: there's no message to count from.
        if (model.unreadMessageId <= 0L) return model
        synchronized(this) {
            var count = current
            if (count == null || count.channelId != model.unreadChannelId || count.readId != model.unreadMessageId) {
                if (!model.isUnreadEstimate) return model
                count = begin(model.unreadChannelId, model.unreadMessageId, 0)
            }
            val shown = count.shown
            // Nothing comes back without the permission to read older messages.
            if (shown <= 0 || (!count.tally.isComplete && shown <= model.unreadCount)) return model
            return WidgetChatStatus.Model(true, model.unreadMessageId, model.unreadChannelId, shown, !count.tally.isComplete)
        }
    }

    private fun countAgain() = synchronized(this) {
        val count = current ?: return@synchronized
        begin(count.channelId, count.readId, count.shown)
    }

    private fun drop() = synchronized(this) {
        current?.stop()
        current = null
    }

    /** Called with the lock held. */
    private fun begin(channelId: Long, readId: Long, before: Int): Count {
        drop()
        val count = Count(channelId, readId, before)
        current = count
        val gateway = StoreStream.getGatewaySocket()
        count.sent = gateway.messageCreate.subscribe {
            // The channel's id and the message's.
            if (g() == channelId) change(count) { onSent(o()) }
        }
        count.deleted = gateway.messageDelete.subscribe {
            val ids = messageIds
            if (this.channelId == channelId && ids != null) change(count) { for (id in ids) onDeleted(id) }
        }
        ask(count)
        return count
    }

    private inline fun change(count: Count, how: UnreadTally.() -> Unit) {
        synchronized(this) {
            if (current !== count) return
            count.tally.how()
        }
        showSoon()
    }

    /** Asks for the page after what's counted so far. */
    private fun ask(count: Count) {
        Utils.threadPool.execute {
            val after = synchronized(this) { if (current === count) count.tally.newestPaged else return@execute }
            try {
                val page = load(count.channelId, after)
                val more = page.size >= PAGE
                change(count) { addPage(page.size, page.newest, !more) }
                if (!more) return@execute
                if (synchronized(this) { count.tally.count < MOST }) askLater(count, GAP_MS) else count.stop()
            } catch (e: Throwable) {
                fix.logger.warn("Couldn't count the new messages: ${e.message}")
                if (++count.failures <= MAX_RETRIES) askLater(count, RETRY_MS)
            }
        }
    }

    private fun askLater(count: Count, delay: Long) {
        Utils.mainThread.postDelayed({ ask(count) }, delay)
    }

    /** Reads only the ids: a hundred messages are a lot to keep for a number. */
    private fun load(channelId: Long, after: Long): Page =
        Http.Request.newDiscordRNRequest("/channels/$channelId/messages?limit=$PAGE&after=$after", "GET").use { request ->
            request.setRequestTimeout(TIMEOUT_MS)
            val response = request.execute()
            if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
            var size = 0
            var newest = after
            JsonReader(response.stream().reader().buffered()).use { json ->
                json.beginArray()
                while (json.hasNext()) {
                    json.beginObject()
                    while (json.hasNext()) {
                        if (json.nextName() == "id") newest = Math.max(newest, json.nextString().toLong()) else json.skipValue()
                    }
                    json.endObject()
                    size++
                }
                json.endArray()
            }
            Page(size, newest)
        }

    /** At most twice a second, as in a busy channel the count changes with every message. */
    private fun showSoon() {
        synchronized(this) {
            if (changePending) return
            changePending = true
        }
        Utils.mainThread.postDelayed(change, SHOW_MS)
    }

    private companion object {
        /** The most messages Discord gives at once. */
        const val PAGE = 100
        const val MOST = 1000
        const val GAP_MS = 1000L
        const val RETRY_MS = 5000L
        const val MAX_RETRIES = 2
        const val TIMEOUT_MS = 15_000
        const val SHOW_MS = 500L
    }
}
