package com.github.yutaplug.fixes.chatposition

import android.os.SystemClock
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.unreadchat.OpenChannel
import com.github.yutaplug.fixes.unreadchat.UnreadPart
import rx.Observable
import rx.Subscription
import rx.functions.Action0
import rx.functions.Func2
import rx.subjects.BehaviorSubject
import rx.subjects.PublishSubject
import java.lang.ref.WeakReference

/**
 * Discord works out a channel's unread messages (the "New messages" line and the bar that counts them) once, when it
 * opens, from the newest message it knows of. It closes its connection in the background, so a channel opened from a
 * notification is opened before Discord hears of the messages sent meanwhile: nothing looks unread, the chat stays at
 * the bottom, and there the new messages are marked read as soon as they're known.
 *
 * Here nothing is marked read while there's no connection. Once it's back and the missed messages are known, the open
 * channel's unread messages are worked out again, and a chat at the bottom goes to the first of them. Only then
 * marking as read goes on.
 */
internal class MissedMessages(private val part: UnreadPart) {
    /** The channel being caught up on, and the last message read in it. */
    private class Missed(val channelId: Long, val readId: Long) {
        val until = SystemClock.uptimeMillis() + GIVE_UP_MS
    }

    /** Whether channels may be marked read. */
    private val settled = BehaviorSubject.l0(true)

    /** The channel whose unread messages have to be worked out again. */
    private val again = PublishSubject.k0<Long>()

    @Volatile private var active = false

    /** Whether the open channel was opened since this started, so the streams below are the ones it uses. */
    @Volatile private var followed = false

    /** Raised each time the connection opens or closes, so that what was started before that is dropped. */
    @Volatile private var turn = 0

    private var connection: Subscription? = null

    /** The chat on screen, given by [FirstUnread]. */
    private var chat: WeakReference<WidgetChatListAdapter>? = null

    fun start() {
        active = true
        followed = false
        // These run once per opened channel. Which channel to mark read, or 0 for none:
        patchStream("com.discord.stores.StoreMessageAck\$init\$1", "call") { original, _ ->
            followed = true
            @Suppress("UNCHECKED_CAST")
            Observable.j(
                original as Observable<Long>,
                settled,
                Func2<Long, Boolean, Long> { channelId, ready -> if (ready || !active) channelId else 0L },
            )
        }
        // The message the line goes after, and whether the bar still applies. Both only take their first look at the
        // newest message, so they're followed anew.
        patchStream("com.discord.stores.StoreReadStates\$computeUnreadMarker\$3", "invoke", ::repeated)
        patchStream("com.discord.widgets.status.WidgetChatStatus\$Model\$Companion\$get\$isUnreadValidObs\$1", "call", ::stillShown)
        var known = false
        connection = StoreStream.getGatewaySocket().connectionReady.subscribe {
            val ready = this == true
            val first = !known
            known = true
            val mine = ++turn
            if (!ready) {
                settled.onNext(false)
                // Otherwise the missed messages in the channel Discord opened at startup were marked read right away,
                // and the bar never came.
                if (!followed) OpenChannel.setUpAgain(part.logger)
            } else if (first) {
                // Already connected when the fix started: nothing was missed.
                settled.onNext(true)
            } else {
                Utils.mainThread.postDelayed({ if (mine == turn) catchUp(mine, false) }, CATCH_UP_MS)
            }
        }
    }

    fun stop() {
        active = false
        turn++
        connection?.unsubscribe()
        connection = null
        chat = null
        settled.onNext(true)
    }

    fun onChat(adapter: WidgetChatListAdapter) {
        if (chat?.get() !== adapter) chat = WeakReference(adapter)
    }

    private fun repeated(original: Observable<*>, channelId: Any?): Observable<*> {
        val now = j0.l.e.k(channelId)
        @Suppress("UNCHECKED_CAST")
        return Observable.m(now as Observable<Any?>, again.y { it == channelId } as Observable<Any?>).Y { original }
    }

    /**
     * Like [repeated], for whether the bar is shown. That stream starts with a "no" until Discord knows, so following
     * it anew took away a bar that was there already, for almost a second after each time the app reconnected. [again]
     * is only told when there are unread messages, so that's a "yes" without waiting for Discord's own delays.
     */
    private fun stillShown(original: Observable<*>, channelId: Any?): Observable<*> {
        @Suppress("UNCHECKED_CAST")
        val shown = original as Observable<Any?>
        // Without its first value.
        val later = Observable.m(j0.l.e.k<Any?>(true), shown.S(1))
        val now = j0.l.e.k<Any?>(shown)
        @Suppress("UNCHECKED_CAST")
        return Observable.m(now as Observable<Any?>, again.y { it == channelId }.G { later } as Observable<Any?>)
            .Y { @Suppress("UNCHECKED_CAST") (it as Observable<Any?>) }
    }

    /** Hooks a lambda of Discord's that returns a stream, at the untyped method its caller uses. */
    private fun patchStream(type: String, name: String, change: (Observable<*>, Any?) -> Observable<*>) {
        part.patcher.patch(
            Class.forName(type).declaredMethods.first { it.name == name && it.returnType == Any::class.java },
            Hook { call ->
                val original = call.result as? Observable<*> ?: return@Hook
                call.result = change(original, call.args[0])
            },
        )
    }

    /**
     * On the stores' own thread, after everything that came in with the connection: what's missed is known there. Some
     * channels' newest messages come a little later though, so when nothing is missed it looks a [last] time.
     */
    private fun catchUp(mine: Int, last: Boolean) {
        ChannelSelector.getInstance().dispatcher.schedule {
            if (mine != turn) return@schedule
            val missed = try {
                findMissed()
            } catch (e: Throwable) {
                part.logger.error("Couldn't look for missed messages", e)
                null
            }
            if (missed == null) {
                if (last) {
                    settled.onNext(true)
                } else {
                    Utils.mainThread.postDelayed({ if (mine == turn) catchUp(mine, true) }, LAST_LOOK_MS)
                }
            } else {
                again.onNext(missed.channelId)
                Utils.mainThread.post { goToMissed(missed, mine) }
            }
        }
    }

    private fun findMissed(): Missed? {
        val channelId = StoreStream.getChannelsSelected().id
        if (channelId <= 0L) return null
        val ack = StoreStream.getMessageAck().getForChannel(channelId) ?: return null
        // Marked unread by you: the line is there already, and it isn't marked read by itself.
        if (ack.isLockedAck) return null
        val newest = StoreStream.getMessagesMostRecent().mostRecentIds[channelId] ?: return null
        return if (newest > ack.messageId) Missed(channelId, ack.messageId) else null
    }

    /** Waits for the chat to have the missed messages, then goes to the first one if it's still at the bottom. */
    private fun goToMissed(missed: Missed, mine: Int) {
        if (mine != turn) return
        if (SystemClock.uptimeMillis() > missed.until) {
            settled.onNext(true)
            return
        }
        val adapter = chat?.get()
        if (adapter == null || !hasMissed(adapter, missed)) {
            Utils.mainThread.postDelayed({ goToMissed(missed, mine) }, LOOK_MS)
            return
        }
        val row = adapter.layoutManager?.findFirstVisibleItemPosition() ?: 0
        if (row > 0) {
            settle(mine)
            return
        }
        var done = false
        val finish = Action0 {
            if (!done) {
                done = true
                settle(mine)
            }
        }
        adapter.scrollToMessageId(0L, finish)
        // Another scroll can take this one's place, and then it never says it's done.
        Utils.mainThread.postDelayed({ finish.call() }, SCROLL_MS)
    }

    private fun hasMissed(adapter: WidgetChatListAdapter, missed: Missed): Boolean {
        val model = ChatPlacement.chat(adapter) ?: return false
        val entries = model.list
        if (model.channelId != missed.channelId || !isAfter(entries, model.newMessagesMarkerMessageId, missed.readId)) return false
        // The list still has its old rows, or is on its way somewhere already.
        if (adapter.internalData !== entries) return false
        if (WidgetChatListAdapter.`access$getScrollToWithHighlight$p`(adapter) != null) return false
        if (ChatPlacement.indexOfDivider(entries) >= 0) return true
        return hasMessages(entries) && !ChatPlacement.reaches(entries, missed.readId)
    }

    /** Whether the line goes after [readId], or after the message [DeletedLastRead] took for it since it's gone. */
    private fun isAfter(entries: List<ChatListEntry>, marker: Long, readId: Long): Boolean {
        if (marker == readId) return true
        if (marker <= 0L || marker > readId) return false
        for (entry in entries) {
            if (entry !is MessageEntry) continue
            val id = entry.message.id
            // Something between them is there: the line is still where it was before.
            if (id > marker && id <= readId) return false
        }
        return true
    }

    private fun hasMessages(entries: List<ChatListEntry>): Boolean {
        for (entry in entries) if (entry is MessageEntry) return true
        return false
    }

    /** Marking as read goes on in a moment, once Discord knows where the list is now. */
    private fun settle(mine: Int) {
        Utils.mainThread.postDelayed({ if (mine == turn) settled.onNext(true) }, SETTLE_MS)
    }

    private companion object {
        /** Discord hands over what comes in in small batches, at most 0.1 seconds after the last of them. */
        const val CATCH_UP_MS = 250L
        const val LAST_LOOK_MS = 450L
        const val LOOK_MS = 100L
        const val GIVE_UP_MS = 5000L
        const val SCROLL_MS = 3000L
        const val SETTLE_MS = 300L
    }
}
