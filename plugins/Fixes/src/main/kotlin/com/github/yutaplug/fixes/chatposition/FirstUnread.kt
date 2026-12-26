package com.github.yutaplug.fixes.chatposition

import android.os.SystemClock
import android.view.View
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.message.Message
import com.discord.stores.StoreChat
import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.WidgetChatList
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterEventsHandler
import com.discord.widgets.chat.list.model.WidgetChatListModel
import com.github.yutaplug.fixes.unreadchat.UnreadPart
import rx.functions.Action0
import java.lang.ref.WeakReference

/**
 * Opening a channel with unread messages, Discord looks for the first one among the 50 newest messages it loads. With
 * more unread messages than that it isn't there, and Discord falls back to the 30th row from the bottom, in the middle
 * of them. When it is there, Discord puts it in the middle of the screen.
 *
 * Here, when the message the unread ones follow isn't loaded, the messages around it are loaded the way jumping to a
 * message does, and the "New messages" divider is put at the top of the screen, like newer Discord, under the bar that
 * counts the new messages.
 *
 * Discord also marks a channel read, which takes that bar away, whenever the newest message is on screen. When a channel
 * opens, it looks before its own scroll has moved the list: always in a channel that was open before, and otherwise
 * when the divider was just above the top. What it sees then is held back until the scroll is done ([holding]). When
 * the messages take a while to load, it even looks at the list while that's still empty, which counts as the bottom,
 * and marks them read once they're in: that's held back too.
 *
 * [MissedMessages] does the same for messages Discord hears of only after the channel opened, and [DeletedLastRead]
 * finds the first unread message when the last one you read was deleted. Tapping the bar goes to the divider the same
 * way ([UnreadBarJump]).
 */
internal class FirstUnread(api: PatcherAPI) : UnreadPart("FirstUnread", api) {
    /** The channel whose unread messages are being loaded, and the message to show the divider after. */
    @Volatile private var loadingChannel = 0L

    @Volatile private var loadingTarget = 0L

    /** The channel going to its divider, and until when at most that's waited for. */
    private var holding = 0L
    private var holdingUntil = 0L

    /** The chat whose place was held back, to look at it again if its scroll never says it's done. */
    private var heldBack: WeakReference<WidgetChatListAdapter>? = null
    private val lookAgain = Runnable { publishHeldBack() }

    /** The scroll waiting for the list to get its rows, and how often it has. */
    private var waiting: WeakReference<WidgetChatListAdapter.ScrollToWithHighlight>? = null
    private var waits = 0

    private val missed = MissedMessages(this)

    private val hostField by lazy {
        WidgetChatListAdapterEventsHandler::class.java.getDeclaredField("host").apply { isAccessible = true }
    }

    private val bannerId by lazy { Utils.getResId("chat_status_unread_messages", "id") }

    override fun start() {
        val run = WidgetChatListAdapter.ScrollToWithHighlight::class.java.getDeclaredMethod("run")
        patcher.patch(
            run,
            PreHook { call ->
                try {
                    val scroll = call.thisObject as WidgetChatListAdapter.ScrollToWithHighlight
                    if (loadFirstUnread(scroll) || dividerToTop(scroll)) call.result = null
                } catch (e: Throwable) {
                    holding = 0L
                    logger.error("Couldn't go to the first unread message", e)
                }
            },
        )
        patcher.patch(
            WidgetChatListAdapter::class.java.getDeclaredMethod("scrollToMessageId", java.lang.Long.TYPE, Action0::class.java),
            Hook { call ->
                val adapter = call.thisObject as WidgetChatListAdapter
                holding = 0L
                val scroll = WidgetChatListAdapter.`access$getScrollToWithHighlight$p`(adapter) ?: return@Hook
                if (scroll.messageId != 0L) return@Hook
                val chat = ChatPlacement.chat(adapter) ?: return@Hook
                if (chat.newMessagesMarkerMessageId > 0L && ChatPlacement.indexOfDivider(chat.list) >= 0) hold(chat.channelId)
            },
        )
        patcher.patch(
            WidgetChatListAdapterEventsHandler::class.java
                .getDeclaredMethod("onInteractionStateUpdated", StoreChat.InteractionState::class.java),
            PreHook { call ->
                val state = call.args[0] as StoreChat.InteractionState
                val adapter = chatOf(call.thisObject)
                if (adapter != null) {
                    missed.onChat(adapter)
                    // Told again once they're loaded.
                    if (state.isAtBottomIgnoringTouch && !state.isTouchedSinceLastJump && isLoading(adapter)) {
                        call.result = null
                        return@PreHook
                    }
                }
                if (holding == 0L) return@PreHook
                if (SystemClock.uptimeMillis() > holdingUntil) {
                    holding = 0L
                } else if (state.channelId == holding && state.isAtBottomIgnoringTouch) {
                    call.result = null
                    if (adapter != null) lookAgainLater(adapter)
                }
            },
        )
        missed.start()
        DeletedLastRead.patch(patcher)
        UnreadBarJump.patch(patcher) { channelId, readId ->
            loadingChannel = channelId
            loadingTarget = readId
        }
        // Loading around a message that's gone (deleted since) would make Discord mark the channel read instead.
        patcher.patch(
            StoreMessagesLoader::class.java.getDeclaredMethod(
                "handleLoadedMessages",
                List::class.java,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                java.lang.Long::class.java,
                java.lang.Long::class.java,
            ),
            PreHook { call ->
                val target = loadingTarget
                if (target == 0L || call.args[1] as Long != loadingChannel || call.args[2] as Long != target) return@PreHook
                @Suppress("UNCHECKED_CAST")
                val loaded = call.args[0] as List<Message>
                if (loaded.isEmpty() || loaded.any { it.id == target }) return@PreHook
                // The newest message before it, else the oldest loaded: the divider is found either way.
                val stand = loaded.filter { it.id < target }.maxByOrNull { it.id } ?: loaded.minByOrNull { it.id }!!
                loadingTarget = stand.id
                call.args[2] = stand.id
            },
        )
    }

    override fun stop() {
        missed.stop()
        Utils.mainThread.removeCallbacks(lookAgain)
        heldBack = null
        loadingChannel = 0L
        loadingTarget = 0L
        holding = 0L
        waiting = null
    }

    private fun lookAgainLater(adapter: WidgetChatListAdapter) {
        heldBack = WeakReference(adapter)
        Utils.mainThread.removeCallbacks(lookAgain)
        Utils.mainThread.postDelayed(lookAgain, holdingUntil - SystemClock.uptimeMillis() + 1)
    }

    /**
     * Discord only looks at where the chat is when it moves. When what it saw was held back for a scroll that ended
     * some other way, a chat at the bottom stayed unread until you scrolled up and down again.
     */
    private fun publishHeldBack() {
        val adapter = heldBack?.get() ?: return
        // The scroll finished, and Discord looked again by itself.
        if (holding == 0L) {
            heldBack = null
            return
        }
        if (SystemClock.uptimeMillis() <= holdingUntil) {
            lookAgainLater(adapter)
            return
        }
        holding = 0L
        heldBack = null
        // A list that's gone counts as being at the bottom.
        if (adapter.recycler.isAttachedToWindow) WidgetChatListAdapter.`access$publishInteractionState`(adapter)
    }

    /** The chat's list, or null when these events are from another one. */
    private fun chatOf(events: Any): WidgetChatListAdapter? {
        val screen = hostField.get(events) as? WidgetChatList ?: return null
        return WidgetChatList.`access$getAdapter$p`(screen)
    }

    private fun isLoading(adapter: WidgetChatListAdapter) = (adapter.data as? WidgetChatListModel)?.isLoadingMessages == true

    private fun hold(channelId: Long) {
        holding = channelId
        holdingUntil = SystemClock.uptimeMillis() + HOLD_MS
    }

    /** When opening a channel whose first unread message isn't loaded: loads it, and tells Discord this scroll is over. */
    private fun loadFirstUnread(scroll: WidgetChatListAdapter.ScrollToWithHighlight): Boolean {
        if (scroll.messageId != 0L) return false
        val chat = ChatPlacement.chat(scroll.adapter) ?: return false
        val marker = chat.newMessagesMarkerMessageId
        val entries = chat.list
        if (marker <= 0L || entries.isEmpty() || ChatPlacement.reaches(entries, marker)) return false
        loadingChannel = chat.channelId
        loadingTarget = marker
        StoreStream.getMessagesLoader().jumpToMessage(chat.channelId, marker)
        ChatPlacement.finish(scroll)
        return true
    }

    /**
     * Puts the divider under the new messages bar, instead of Discord's scroll to the middle of the screen. Returns
     * whether it did: not when there's no divider (yet), or the scroll is to something else.
     */
    private fun dividerToTop(scroll: WidgetChatListAdapter.ScrollToWithHighlight): Boolean {
        val adapter = scroll.adapter
        // A newer scroll took its place.
        if (WidgetChatListAdapter.`access$getScrollToWithHighlight$p`(adapter) !== scroll) return false
        val chat = ChatPlacement.chat(adapter) ?: return false
        val id = scroll.messageId
        val tapped = UnreadBarJump.started(scroll)
        val loaded = tapped || (id != 0L && chat.channelId == loadingChannel && id == loadingTarget)
        if (id != 0L && !loaded) return false
        if (chat.newMessagesMarkerMessageId <= 0L) return false
        val divider = ChatPlacement.indexOfDivider(chat.list)
        if (divider < 0) return false
        hold(chat.channelId)
        if (adapter.internalData !== chat.list && waitForRows(scroll)) return true
        waiting = null
        if (loaded) {
            loadingChannel = 0L
            loadingTarget = 0L
        }
        ChatPlacement.place(adapter, divider, bannerHeight(adapter)) {
            // Only if nothing else has started scrolling since: ending that one isn't up to this.
            if (WidgetChatListAdapter.`access$getScrollToWithHighlight$p`(adapter) === scroll) {
                keepUnread(adapter, divider)
                holding = 0L
                ChatPlacement.finish(scroll)
            }
        }
        return true
    }

    /** Runs [scroll] again in a moment: the list works out what changed on another thread, and still has its old rows. */
    private fun waitForRows(scroll: WidgetChatListAdapter.ScrollToWithHighlight): Boolean {
        if (waiting?.get() !== scroll) {
            waiting = WeakReference(scroll)
            waits = 0
        }
        if (waits++ >= MAX_WAITS) return false
        // Discord's cancel() takes it out of the same list.
        return scroll.adapter.recycler.postDelayed(scroll, WAIT_MS)
    }

    /** How much of the list's top the new messages bar covers, also while it isn't shown yet. */
    private fun bannerHeight(adapter: WidgetChatListAdapter): Int {
        val list = adapter.recycler
        val banner = list.rootView.findViewById<View>(bannerId) ?: return 0
        if (banner.isShown && banner.height > 0) return banner.height
        banner.measure(
            View.MeasureSpec.makeMeasureSpec(list.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return banner.measuredHeight
    }

    /**
     * When the unread messages are only a little too long for the screen, the newest one is still partly on it, and
     * Discord would mark them all read. Moves the list down until it isn't, as long as the divider stays in the upper half.
     */
    private fun keepUnread(adapter: WidgetChatListAdapter, divider: Int) {
        val list = adapter.recycler
        val layout = adapter.layoutManager ?: return
        val newest = layout.findViewByPosition(0) ?: return
        val end = list.height - list.paddingBottom
        // All of it is on screen: so are all the unread messages.
        if (newest.bottom <= end) return
        val by = end - newest.top + 1
        val line = layout.findViewByPosition(divider) ?: return
        if (by > 0 && line.top + by <= list.height / 2) list.scrollBy(0, -by)
    }

    private companion object {
        const val HOLD_MS = 3000L
        const val WAIT_MS = 30L
        const val MAX_WAITS = 30
    }
}
