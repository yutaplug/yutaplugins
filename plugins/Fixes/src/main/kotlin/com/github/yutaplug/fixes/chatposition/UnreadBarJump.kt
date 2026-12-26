package com.github.yutaplug.fixes.chatposition

import android.os.SystemClock
import android.view.View
import com.aliucord.patcher.PreHook
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.status.WidgetChatStatus
import com.github.yutaplug.fixes.FixPatcher
import java.lang.ref.WeakReference

/**
 * Tapping the bar that counts the new messages jumps to the last message you read, the one above the "New messages"
 * line. Discord then goes to the line instead, since both have the same id. A tapped reply to that message starts the
 * very same jump but should go to the message, so this remembers which jump came from the bar.
 */
internal object UnreadBarJump {
    private var channelId = 0L
    private var messageId = 0L
    private var until = 0L

    /** The scroll the last tap led to. It looks for its row several times while messages load. */
    private var scroll: WeakReference<WidgetChatListAdapter.ScrollToWithHighlight>? = null

    /** Hooks the bar's tap with [patcher]. [onTap] gets its channel and the last message read, before Discord jumps. */
    fun patch(patcher: FixPatcher, onTap: (Long, Long) -> Unit = { _, _ -> }) {
        val type = Class.forName("com.discord.widgets.status.WidgetChatStatus\$configureUI\$1")
        val dataField = type.getDeclaredField("\$data").apply { isAccessible = true }
        patcher.patch(
            type.getDeclaredMethod("onClick", View::class.java),
            PreHook { call ->
                val data = dataField.get(call.thisObject) as WidgetChatStatus.Model
                channelId = data.unreadChannelId
                messageId = data.unreadMessageId
                until = SystemClock.uptimeMillis() + WAIT_MS
                onTap(channelId, messageId)
            },
        )
    }

    /** Whether [of] is the jump a tap on the bar started. Only the first jump to that message after the tap is. */
    fun started(of: WidgetChatListAdapter.ScrollToWithHighlight): Boolean {
        if (scroll?.get() === of) return true
        if (messageId <= 0L || of.messageId != messageId || of.adapter.data.channelId != channelId) return false
        messageId = 0L
        if (SystemClock.uptimeMillis() > until) return false
        scroll = WeakReference(of)
        return true
    }

    /** The messages may have to be loaded first. */
    private const val WAIT_MS = 10_000L
}
