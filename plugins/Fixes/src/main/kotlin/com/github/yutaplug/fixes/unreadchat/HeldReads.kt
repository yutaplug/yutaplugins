package com.github.yutaplug.fixes.unreadchat

import com.aliucord.patcher.Hook
import com.discord.models.application.Unread
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.FixPatcher
import rx.Observable
import rx.functions.Func2

/**
 * Keeps Discord from marking the open channel read while [away] says true, and works out its "New messages" line again
 * when that ends with unread messages: Discord only does so when a channel opens.
 *
 * Only for channels opened after [start], see [followed].
 */
internal class HeldReads(private val patcher: FixPatcher, private val away: () -> Observable<Boolean>) {
    /** Off after [stop]: what was added to Discord's streams stays there until another channel opens. */
    @Volatile private var active = false

    /** Whether the open channel was opened since [start], so its marking as read goes through here. */
    @Volatile var followed = false
        private set

    fun start() {
        active = true
        followed = false
        // Which channel to mark read, or 0 for none. Runs once per opened channel, like the one below.
        patchStream("com.discord.stores.StoreMessageAck\$init\$1", "call") { original, _ ->
            followed = true
            @Suppress("UNCHECKED_CAST")
            Observable.j(
                original as Observable<Long>,
                away(),
                Func2<Long, Boolean, Long> { channelId, isAway -> if (isAway && active) 0L else channelId },
            )
        }
        // The message the "New messages" line goes after. Following the stream anew makes it look at what's read now.
        patchStream("com.discord.stores.StoreReadStates\$computeUnreadMarker\$3", "invoke") { original, channelId ->
            @Suppress("UNCHECKED_CAST")
            val marker = original as Observable<Unread.Marker>
            var first = true
            away()
                .y { isAway ->
                    val follow = first || (active && !isAway && hasUnread(channelId as Long))
                    first = false
                    follow
                }
                .Y { marker }
        }
    }

    /** The hooks go with the [patcher]'s. */
    fun stop() {
        active = false
    }

    /** Hooks a lambda of Discord's that returns a stream, at the untyped method its caller uses. */
    private fun patchStream(type: String, name: String, change: (Observable<*>, Any?) -> Observable<*>) {
        patcher.patch(
            Class.forName(type).declaredMethods.first { it.name == name && it.returnType == Any::class.java },
            Hook { call ->
                val original = call.result as? Observable<*> ?: return@Hook
                call.result = change(original, call.args[0])
            },
        )
    }

    private fun hasUnread(channelId: Long): Boolean {
        val read = StoreStream.getMessageAck().getForChannel(channelId)?.messageId ?: return false
        return (StoreStream.getMessagesMostRecent().mostRecentIds[channelId] ?: return false) > read
    }
}
