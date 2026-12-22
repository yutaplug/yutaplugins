package com.github.yutaplug.fixes.unreadchat

import android.content.Context
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.application.Unread
import com.discord.stores.StoreMessages
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.Fix
import rx.Observable
import rx.functions.Func2
import rx.subjects.BehaviorSubject

/**
 * Discord places the red "New messages" line when a channel opens and keeps it until another one does. Sending a
 * message marks the channel read, but leaves the line (so does the Mark As Read of the bar at the top). Here a send
 * takes both away: the message they follow is dropped when it's older than the newest one at the time of sending.
 */
internal class ReadOnSendFix :
    Fix(
        "ReadOnSend",
        "Clear the New messages line when sending",
        "Sending a message in a channel takes away the red \"New messages\" line and the bar at the top that counts " +
            "the new messages.",
    ) {
    override fun start(context: Context) {
        SentPlace.active = true
        // Runs once per opened channel.
        patcher.patch(
            Class.forName("com.discord.stores.StoreReadStates\$computeUnreadMarker\$3").declaredMethods
                .first { it.name == "invoke" && it.returnType == Any::class.java },
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val marker = call.result as? Observable<Unread.Marker> ?: return@Hook
                call.result = Observable.j(
                    marker,
                    SentPlace.last,
                    Func2<Unread.Marker, SentPlace.Place, Unread.Marker> { at, sent ->
                        if (isCleared(at, sent)) Unread.Marker(at.channelId, null) else at
                    },
                )
            },
        )
        // The other sendMessage is for slash commands.
        patcher.patch(
            StoreMessages::class.java.declaredMethods
                .first { it.name == "sendMessage" && it.parameterTypes[0] == Long::class.javaPrimitiveType },
            PreHook { call -> SentPlace.sent(call.args[0] as Long) },
        )
    }

    override fun stop(context: Context) {
        SentPlace.active = false
    }

    private fun isCleared(marker: Unread.Marker, sent: SentPlace.Place): Boolean {
        if (!SentPlace.active || marker.channelId != sent.channelId) return false
        if ((marker.messageId ?: return false) >= sent.newest) return false
        // You marked it unread yourself since.
        return StoreStream.getMessageAck().getForChannel(sent.channelId)?.isLockedAck != true
    }
}

/** Where you last sent a message in the open channel. */
internal object SentPlace {
    class Place(val channelId: Long, val newest: Long)

    @Volatile var active = false

    val last: BehaviorSubject<Place> = BehaviorSubject.l0(Place(0L, 0L))

    /** Called for each message sent, from any thread. */
    fun sent(channelId: Long) {
        if (!active) return
        Utils.mainThread.post {
            if (StoreStream.getChannelsSelected().id != channelId) return@post
            val newest = StoreStream.getMessagesMostRecent().mostRecentIds[channelId] ?: return@post
            last.onNext(Place(channelId, newest))
        }
    }
}
