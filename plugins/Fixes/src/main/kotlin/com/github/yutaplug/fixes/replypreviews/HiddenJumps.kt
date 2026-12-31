package com.github.yutaplug.fixes.replypreviews

import android.os.SystemClock
import com.aliucord.Utils
import com.discord.models.message.Message
import com.discord.stores.StoreMessageReplies
import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.model.WidgetChatListModelMessages
import com.github.yutaplug.fixes.ChatRows
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.chatposition.ChatPlacement
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.util.Calendar
import java.util.Locale

/**
 * Jumping to a message from someone you blocked. Discord gathers a run of those into one "N blocked messages" row, so
 * the message has no row of its own, and the jump went to an older message. Here the row is opened first, like a tap
 * on it does, and Discord's own retries of the jump then find the message.
 *
 * Which row a message is under is worked out where the chat's rows are made, since only that knows everyone who's
 * hidden there: people you ignored are added to it by "Hide ignored messages too".
 */
internal class HiddenJumps {
    /** The message a jump is looking for. */
    private class Search(val scroll: WeakReference<WidgetChatListAdapter.ScrollToWithHighlight>, val messageId: Long) {
        val until = SystemClock.uptimeMillis() + SEARCH_MS

        /** The rows opened for it, so none is closed again by a second tap. Only used where the rows are made. */
        val opened = HashSet<Long>()

        /** Set once the rows were made and the message isn't under one: it's shown, or gone. */
        @Volatile var notHidden = false
    }

    @Volatile private var search: Search? = null

    /** The message whose reply was tapped last, by a tap that's meant for the message itself. */
    private var tapped = 0L

    fun start(patcher: FixPatcher) {
        val build = Class.forName("com.discord.widgets.chat.list.model.WidgetChatListModelMessages\$Companion\$get\$1")
            .declaredMethods.first { it.name == "invoke" && it.parameterTypes[BLOCKED_ARGUMENT] == Map::class.java }
        patcher.patch(
            build,
            // After the hook that adds the people you ignored.
            object : XC_MethodHook(PRIORITY_LOWEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val current = search ?: return
                    if (SystemClock.uptimeMillis() > current.until) {
                        search = null
                        return
                    }
                    open(
                        current,
                        call.args[0] as WidgetChatListModelMessages.MessagesWithMetadata,
                        call.args[BLOCKED_ARGUMENT] as Map<*, *>,
                        call.args[OPENED_ARGUMENT] as List<*>,
                    )
                }
            },
        )
    }

    fun stop() {
        search = null
        tapped = 0L
    }

    /** Jumps to [message], the one a reply is to. */
    fun jumpTo(message: Message) {
        tapped = message.id
        StoreStream.getMessagesLoader().jumpToMessage(message.channelId, message.id)
    }

    /** Whether [scroll] has to wait because its message is hidden, and is being shown. Discord then tries again soon. */
    fun waits(scroll: WidgetChatListAdapter.ScrollToWithHighlight, entries: List<ChatListEntry>): Boolean {
        val id = scroll.messageId
        if (id <= StoreMessagesLoader.SCROLL_TO_LATEST) return false
        val current = search?.takeIf { it.scroll.get() === scroll }
        if (current != null) {
            if (current.notHidden || SystemClock.uptimeMillis() > current.until || ChatPlacement.indexOfMessage(entries, id) >= 0) {
                search = null
                return false
            }
            return true
        }
        val chat = scroll.adapter.data
        val wasTapped = tapped == id
        // Going to the unread messages jumps to the last one you read, which should stay hidden.
        if (id == chat.newMessagesMarkerMessageId && !wasTapped) return false
        if (wasTapped) tapped = 0L
        if (ChatPlacement.indexOfMessage(entries, id) >= 0) return false
        // Deleted, or not loaded.
        if (StoreStream.getMessages().getMessage(chat.channelId, id) == null) return false
        search = Search(WeakReference(scroll), id)
        ChatRows.rebuild()
        return true
    }

    private fun open(
        current: Search,
        chat: WidgetChatListModelMessages.MessagesWithMetadata,
        hidden: Map<*, *>,
        opened: List<*>,
    ) {
        val run = HiddenRun()
        for (message in chat.messages) {
            val first = run.next(message.id, message.timestamp?.g() ?: 0L, hidden.containsKey(authorOf(message, chat)))
            if (message.id != current.messageId) continue
            if (first == 0L) {
                current.notHidden = true
            } else if (first !in opened && current.opened.add(first)) {
                Utils.mainThread.post { StoreStream.getChat().toggleBlockedMessageGroup(first) }
            }
            return
        }
    }

    /** Whose message Discord takes it for: a thread's first one stands for the message the thread was made from. */
    private fun authorOf(message: Message, chat: WidgetChatListModelMessages.MessagesWithMetadata): Long? {
        if (message.type == THREAD_START) {
            val start = chat.parentChannelMessageReplyState[message.messageReference?.c()]
            if (start is StoreMessageReplies.MessageState.Loaded) return start.message.author?.id
        }
        return message.author?.id
    }

    private companion object {
        /** Which arguments of the function that makes the rows are the blocked people, by id, and the opened rows. */
        const val BLOCKED_ARGUMENT = 2
        const val OPENED_ARGUMENT = 3

        const val THREAD_START = 21

        /** Less than the 2 seconds Discord tries for, so a jump that can't be helped still ends like it did. */
        const val SEARCH_MS = 1_500L
    }
}

/**
 * Finds the first message of each run of hidden ones, whose id is what Discord knows the run's row by. A run ends at a
 * message that's shown and at each new day.
 */
internal class HiddenRun {
    private var first = 0L
    private var nextDay = 0L

    /** Given the messages from the oldest on: the first message of the run this one is in, or 0 when it's shown. */
    fun next(id: Long, time: Long, isHidden: Boolean): Long {
        if (time > nextDay) {
            first = 0L
            nextDay = dayAfter(time)
        }
        if (!isHidden) first = 0L else if (first == 0L) first = id
        return first
    }

    /** As Discord does it for the dates between messages. */
    private fun dayAfter(time: Long): Long {
        val day = Calendar.getInstance(Locale.ROOT)
        day.timeInMillis = time
        day.add(Calendar.DAY_OF_MONTH, 1)
        day.set(Calendar.HOUR_OF_DAY, 0)
        day.set(Calendar.MINUTE, 0)
        day.set(Calendar.SECOND, 0)
        return day.timeInMillis
    }
}
