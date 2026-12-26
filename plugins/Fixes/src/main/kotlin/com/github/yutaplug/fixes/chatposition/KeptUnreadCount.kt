package com.github.yutaplug.fixes.chatposition

import com.aliucord.api.PatcherAPI
import com.aliucord.utils.RxUtils.subscribe
import com.discord.models.application.Unread
import com.discord.models.message.Message
import com.discord.stores.StoreMessages
import com.discord.stores.StoreMessagesHolder
import com.discord.stores.StoreStream
import com.discord.widgets.status.WidgetChatStatus
import com.github.yutaplug.fixes.unreadchat.UnreadPart
import de.robv.android.xposed.XC_MethodHook
import rx.Subscription

/**
 * Discord counts the new messages among the loaded ones. Going to an older message, like from a reply, loads the ones
 * around it instead, so the bar said "25+" when none of them were new, or only counted the few that were. Here the
 * number stays right meanwhile ([UnreadTotal]). [onChange] is called when the bar has to show it again.
 */
internal class KeptUnreadCount(api: PatcherAPI, private val onChange: () -> Unit) : UnreadPart("KeptUnreadCount", api) {
    /** The open channel's count. [shownId] is the message the bar counts from: [DeletedLastRead] can replace the read one. */
    private class Kept(val channelId: Long, val readId: Long) {
        val total = UnreadTotal(readId)
        var shownId = 0L
        var sent: Subscription? = null
        var deleted: Subscription? = null

        /** Off while subscribing: Discord repeats the last message sent and deleted then, which are counted already. */
        var following = false

        fun unfollow() {
            following = false
            sent?.unsubscribe()
            deleted?.unsubscribe()
            sent = null
            deleted = null
        }
    }

    /** Everything about it is guarded by this object's lock. */
    private var current: Kept? = null

    private val holderField by lazy { StoreMessages::class.java.getDeclaredField("holder").apply { isAccessible = true } }
    private val isDetached by lazy {
        StoreMessagesHolder::class.java.getDeclaredMethod("isChannelDetached", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
    }

    override fun start() {
        // Makes the open channel's unread state each time its loaded messages change.
        val type = Class.forName("com.discord.stores.StoreReadStates\$computeUnreadMarker\$4\$1")
        val markerField = type.getDeclaredField("\$marker").apply { isAccessible = true }
        patcher.patch(
            type.declaredMethods.first { it.name == "call" && it.returnType == Any::class.java },
            // The highest runs last after the method, so this sees what [DeletedLastRead] made of it.
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun afterHookedMethod(call: MethodHookParam) {
                    try {
                        val unread = call.result as? Unread ?: return
                        @Suppress("UNCHECKED_CAST")
                        val messages = call.args[0] as List<Message>
                        val count = countFor(markerField.get(call.thisObject) as Unread.Marker, unread, messages)
                        if (count != unread.count) call.result = Unread(unread.marker, count)
                    } catch (e: Throwable) {
                        logger.error("Couldn't count the new messages", e)
                    }
                }
            },
        )
    }

    override fun stop() {
        drop()
        onChange()
    }

    private fun countFor(read: Unread.Marker, unread: Unread, messages: List<Message>): Int {
        val readId = read.messageId
        val shownId = unread.marker.messageId
        if (readId == null || shownId == null) {
            drop()
            return unread.count
        }
        // Asked before taking the lock: Discord holds its own while it changes this.
        val hasNewest = isDetached.invoke(holderField.get(StoreStream.getMessages()), read.channelId) != true
        val count: Int
        val tell: Boolean
        synchronized(this) {
            var kept = current
            if (kept == null || kept.channelId != read.channelId || kept.readId != readId) {
                drop()
                kept = Kept(read.channelId, readId)
                current = kept
            }
            kept.shownId = shownId
            val wasAway = kept.total.isAway
            kept.total.onLoaded(messages.size, hasNewest) { messages[it].id }
            val isAway = kept.total.isAway
            if (isAway && !wasAway) follow(kept) else if (!isAway) kept.unfollow()
            count = kept.total.count
            tell = isAway || wasAway || !kept.total.isKnown
        }
        if (tell) onChange()
        return count
    }

    /** Called with the lock held. */
    private fun follow(kept: Kept) {
        val gateway = StoreStream.getGatewaySocket()
        kept.sent = gateway.messageCreate.subscribe {
            // The channel's id and the message's.
            if (g() == kept.channelId) change(kept) { onSent(o()) }
        }
        kept.deleted = gateway.messageDelete.subscribe {
            val ids = messageIds
            if (channelId == kept.channelId && ids != null) change(kept) { for (id in ids) onDeleted(id) }
        }
        kept.following = true
    }

    private inline fun change(kept: Kept, how: UnreadTotal.() -> Unit) {
        synchronized(this) {
            if (current !== kept || !kept.following) return
            kept.total.how()
        }
        onChange()
    }

    private fun drop() = synchronized(this) {
        current?.unfollow()
        current = null
    }

    /** What the bar shows instead of [model]. */
    fun corrected(model: WidgetChatStatus.Model): WidgetChatStatus.Model = synchronized(this) {
        val kept = current
        if (kept == null || !model.unreadVisible || kept.channelId != model.unreadChannelId || kept.shownId != model.unreadMessageId) {
            return model
        }
        val count = kept.total.count
        if (count <= 0) return model
        val shown = Math.min(count, MOST)
        return WidgetChatStatus.Model(true, model.unreadMessageId, model.unreadChannelId, shown, count >= MOST || !kept.total.isKnown)
    }

    private companion object {
        /** As many messages as Discord loads at once: with this many there can be more. */
        const val MOST = 50
    }
}
