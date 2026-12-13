package com.github.yutaplug.fixes.instantmessages

import android.content.Context
import android.os.Build
import android.view.View
import android.view.WindowInsetsAnimation
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.message.Message
import com.discord.widgets.chat.input.SmoothKeyboardReactionHelper
import com.discord.widgets.chat.list.WidgetChatList
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Sending a message feels instant, as in newer Discord:
 * - the chat goes to the bottom the moment a message of yours shows up;
 * - when Discord swaps the "sending" copy of a message for the sent one, the chat briefly shows both copies, or
 *   neither. Those chat updates wait (up to [WAIT_MS]) for the swap to finish, so nothing flickers or jumps;
 * - no chat list or keyboard animations, and messages being sent aren't greyed out: they look sent at once (unless
 *   [greyOut] is on, which keeps Discord's grey while a message is sent).
 */
internal class InstantSend :
    Fix(
        "InstantMessages",
        "Instant messages",
        "Messages you send show up right away, without animations, flickering or jumping while they're sent.",
    ) {
    /**
     * A chat update that waits for a swap to finish; the newest replaces older ones, but the deadline stays. It's the
     * map's value, so it holds its chat weakly: posted to a list that's gone, it never runs to take itself out.
     */
    private inner class Waiting(chat: WidgetChatListAdapter, var data: WidgetChatListAdapter.Data) : Runnable {
        private val chatRef = WeakReference(chat)

        override fun run() {
            val chat = chatRef.get() ?: return
            if (waiting[chat] !== this) return
            waiting.remove(chat)
            val shown = chat.data
            if (shown.channelId != data.channelId || shown.userId != data.userId) return
            applying = chat
            try {
                chat.setData(data)
            } finally {
                applying = null
            }
        }
    }

    private val greyOut = FixOption(
        "instantMessagesGreyOut",
        "Grey out messages being sent",
        "Shows a message you send greyed out until it's sent, like Discord does.",
        false,
    )

    override val fixOptions get() = listOf(greyOut)

    private val waiting = WeakHashMap<WidgetChatListAdapter, Waiting>()

    /** The chat whose waiting update is being applied now, which mustn't wait again. */
    private var applying: WidgetChatListAdapter? = null

    /** Each chat list's own item animator, kept while the list has none. */
    private val animators = WeakHashMap<RecyclerView, RecyclerView.ItemAnimator>()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapter::class.java.getDeclaredMethod("setData", WidgetChatListAdapter.Data::class.java),
            PreHook { call ->
                val chat = call.thisObject as WidgetChatListAdapter
                val next = call.args[0] as WidgetChatListAdapter.Data
                dropAnimator(chat.recycler)
                if (applying !== chat && shouldWait(chat, next)) {
                    call.result = null
                } else {
                    toBottomForMine(chat, next)
                }
            },
        )
        patchAnimations()
        if (!isOptionOn(greyOut)) patchGrey()
    }

    override fun stop(context: Context) {
        // Show what waited now, rather than dropping it.
        for (chat in ArrayList(waiting.keys)) {
            val entry = waiting[chat] ?: continue
            chat.recycler.removeCallbacks(entry)
            entry.run()
        }
        waiting.clear()
        for ((list, animator) in animators) if (list.itemAnimator == null) list.itemAnimator = animator
        animators.clear()
    }

    private fun patchAnimations() {
        val keepOff = Hook { call ->
            val screen = call.thisObject as WidgetChatList
            val list = WidgetChatList.`access$getAdapter$p`(screen)?.recycler ?: return@Hook
            dropAnimator(list)
            // Discord keeps the list's animator to put it back later: that has to be its real one, not none.
            animators[list]?.let { defaultAnimator.set(screen, it) }
        }
        patcher.patch(WidgetChatList::class.java.getDeclaredMethod("onViewBoundOrOnResume"), keepOff)
        patcher.patch(WidgetChatList::class.java.getDeclaredMethod("enableItemAnimations"), keepOff)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Without the keyboard animation, the chat moves with the keyboard at once.
            patcher.patch(
                SmoothKeyboardReactionHelper.Callback::class.java.getDeclaredMethod(
                    "onStart",
                    WindowInsetsAnimation::class.java,
                    WindowInsetsAnimation.Bounds::class.java,
                ),
                PreHook { call -> call.result = call.args[1] },
            )
        }
    }

    /** Discord greys out a message's text while it's sent; full strength instead. */
    private fun patchGrey() {
        val textId = Utils.getResId("chat_list_adapter_item_text", "id")
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val message = (call.args[1] as? MessageEntry)?.message ?: return@Hook
                if (!sending(message)) return@Hook
                (call.thisObject as WidgetChatListAdapterItemMessage).itemView.findViewById<View>(textId)?.alpha = 1f
            },
        )
    }

    private fun dropAnimator(list: RecyclerView) {
        val animator = list.itemAnimator ?: return
        animators.getOrPut(list) { animator }
        list.itemAnimator = null
    }

    /**
     * Whether [next] is a halfway point of a swap: a sending message next to its sent copy, or a sending message gone
     * before its sent copy is there. A message you just sent is never held back.
     */
    private fun shouldWait(chat: WidgetChatListAdapter, next: WidgetChatListAdapter.Data): Boolean {
        val shown = chat.data
        if (shown.channelId != next.channelId || shown.userId != next.userId) {
            forget(chat)
            return false
        }
        val after = messages(next.list)
        val before = messages(shown.list)
        var halfway = false
        for (message in after) {
            if (!sending(message)) continue
            // A new sending message: shown at once.
            if (before.none { sending(it) && sameMessage(it, message) }) {
                forget(chat)
                return false
            }
            if (after.any { !it.isLocal && sameMessage(it, message) }) halfway = true
        }
        if (!halfway) halfway = before.any { old -> sending(old) && after.none { sameMessage(it, old) } }
        if (!halfway) {
            forget(chat)
            return false
        }
        val entry = waiting[chat]
        if (entry != null) {
            entry.data = next
            return true
        }
        val created = Waiting(chat, next)
        if (!chat.recycler.postDelayed(created, WAIT_MS)) return false
        waiting[chat] = created
        return true
    }

    private fun forget(chat: WidgetChatListAdapter) {
        waiting.remove(chat)?.let { chat.recycler.removeCallbacks(it) }
    }

    /** Goes to the bottom when a message of yours appears, sending or sent. */
    private fun toBottomForMine(chat: WidgetChatListAdapter, next: WidgetChatListAdapter.Data) {
        val shown = chat.data
        if (shown.channelId != next.channelId) return
        val before = messages(shown.list)
        val after = messages(next.list)
        val newest = after.firstOrNull() ?: return
        val knownIds = HashSet<Long>()
        val knownNonces = HashSet<String>()
        for (message in before) {
            knownIds.add(message.id)
            message.nonce?.let { knownNonces.add(it) }
        }
        fun newAndMine(message: Message) = message.author?.id == next.userId && message.id !in knownIds &&
            (message.nonce == null || message.nonce !in knownNonces)
        val appeared = after.any { sending(it) && newAndMine(it) } ||
            (!newest.isLocal && newAndMine(newest) && before.isNotEmpty() && newest.id > before[0].id)
        if (!appeared) return
        val layout = chat.layoutManager ?: return
        chat.recycler.stopScroll()
        layout.scrollToPositionWithOffset(0, 0)
    }

    /** The messages in a chat's rows, newest first. */
    private fun messages(rows: List<ChatListEntry>): List<Message> {
        val out = ArrayList<Message>()
        for (row in rows) if (row is MessageEntry) out.add(row.message)
        return out
    }

    private fun sending(message: Message) = message.type == TYPE_SENDING

    /** By id, or by nonce: how a sending copy and its sent copy match. */
    private fun sameMessage(a: Message, b: Message) =
        a.channelId == b.channelId && (a.id == b.id || (b.nonce != null && a.nonce == b.nonce))

    private companion object {
        /** `Message.type` while a message is being sent. */
        const val TYPE_SENDING = -1
        const val WAIT_MS = 500L

        val defaultAnimator = WidgetChatList::class.java.getDeclaredField("defaultItemAnimator").apply { isAccessible = true }
    }
}
