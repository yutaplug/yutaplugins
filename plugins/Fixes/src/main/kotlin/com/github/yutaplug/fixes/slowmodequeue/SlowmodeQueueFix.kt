package com.github.yutaplug.fixes.slowmodequeue

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.message.MessageReference
import com.discord.api.message.allowedmentions.MessageAllowedMentions
import com.discord.api.message.allowedmentions.MessageAllowedMentionsTypes
import com.discord.api.premium.PremiumTier
import com.discord.databinding.WidgetChatOverlayBinding
import com.discord.models.user.User
import com.discord.stores.StoreLocalMessagesHolder
import com.discord.stores.StoreMessages
import com.discord.stores.StoreSlowMode
import com.discord.stores.StoreStream
import com.discord.utilities.messagesend.MessageResult
import com.discord.utilities.rest.SendUtils
import com.discord.utilities.time.ClockFactory
import com.discord.widgets.chat.input.WidgetChatInput
import com.discord.widgets.chat.input.`WidgetChatInput$configureSendListeners$7$1`
import com.discord.widgets.chat.input.`WidgetChatInput$configureSendListeners$7`
import com.discord.widgets.chat.overlay.ChatTypingModel
import com.discord.widgets.chat.overlay.WidgetChatOverlay
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.SafeFile
import com.github.yutaplug.fixes.fakenitro.Sending
import de.robv.android.xposed.XC_MethodHook
import java.io.File
import java.lang.ref.WeakReference

/** Set while the chat box's message is on its way to the queue instead of to Discord. Main thread only. */
internal object QueueingNow {
    /** The channel it's for, or 0. */
    var channelId = 0L
}

/**
 * Discord refuses to send while a channel's slowmode counts down. Here the message is kept and sent once it ends, one
 * for each time.
 *
 * The chat box checks the slowmode before anything else, so that check is skipped and the message goes the normal way
 * up to [Sending.send], through everything that changes a message there (Fake emojis, other plugins). What arrives
 * there is what's kept.
 */
internal class SlowmodeQueueFix :
    Fix(
        "SlowmodeQueue",
        "Queue messages in slowmode",
        "Sending a message while a channel's slowmode counts down keeps it and sends it when the slowmode ends, one " +
            "message each time. Tap the line above the chat box to see, edit or cancel waiting messages. Only for text " +
            "and replies, not files or stickers. The app has to stay running: messages more than 5 minutes late wait " +
            "until you send them yourself.",
    ) {
    private val waiting = WaitingMessages()
    private var loaded = false

    /** The channels whose message was given to Discord, which hasn't said yet how it went. */
    private val sending = HashSet<Long>()

    private val timer = Handler(Looper.getMainLooper())
    private val tick = Runnable { sendDue() }

    /** Only StoreStream's Companion has it, and from Kotlin that name means the nested class. */
    private val pendingReplies by lazy {
        (StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion).pendingReplies
    }

    private var file: SafeFile? = null
    private val writing = Any()

    /** What to write next. Always the newest, whichever thread gets to it. */
    @Volatile private var unsaved: String? = null

    private var explained = false

    // The line above the chat box, and what Discord last showed in it. Weak: they belong to the screen.
    private var line: WeakReference<WidgetChatOverlay.TypingIndicatorViewHolder>? = null
    private var lineModel: ChatTypingModel? = null

    /** The line that opens the page when it's tapped. */
    private var tapped: WeakReference<View>? = null

    private var page: WeakReference<QueuedMessagesPage>? = null

    private val bindingField by lazy {
        WidgetChatOverlay.TypingIndicatorViewHolder::class.java.getDeclaredField("binding").apply { isAccessible = true }
    }
    private val localMessages by lazy {
        StoreMessages::class.java.getDeclaredField("localMessagesHolder").apply { isAccessible = true }
    }

    override val fixActions
        get() = listOf(
            FixAction("Queued messages", "See, edit, send or cancel the messages that are waiting for a slowmode.") {
                Utils.openPageWithProxy(it, QueuedMessagesPage(this))
            },
        )

    private val me: Long get() = StoreStream.getUsers().me.id

    fun now(): Long = ClockFactory.get().currentTimeMillis()

    override fun start(context: Context) {
        load(context)

        patcher.patch(
            `WidgetChatInput$configureSendListeners$7`::class.java.declaredMethods.first { it.name == "onSend" },
            object : XC_MethodHook() {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    try {
                        if (sendToQueue(call)) call.result = null
                    } catch (e: Throwable) {
                        logger.error("Couldn't queue a message", e)
                    }
                }
            },
        )
        patcher.patch(
            Sending.send,
            // Last, so it gets the text as it would have been sent.
            object : XC_MethodHook(PRIORITY_LOWEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val channelId = QueueingNow.channelId
                    if (channelId == 0L || call.args[3] != channelId) return
                    val stickers = call.args[4] as? List<*>
                    if (!stickers.isNullOrEmpty() || call.args[2].let { it is WithFiles && it.attachments?.isNotEmpty() == true }) {
                        Utils.showToast("Only text can wait for the slowmode")
                        call.result = false
                        return
                    }
                    val text = call.args[0] as String
                    // Discord itself says that it's too long, and does nothing without a text.
                    if (text.isEmpty() || text.length > longest()) return
                    @Suppress("UNCHECKED_CAST")
                    call.result = keep(channelId, text, call.args[1] as? List<User> ?: emptyList())
                }
            },
        )
        // Once a second while a slowmode counts down, and when someone starts or stops typing.
        patcher.patch(
            WidgetChatOverlay.TypingIndicatorViewHolder::class.java.getDeclaredMethod("configureUI", ChatTypingModel::class.java),
            Hook { call ->
                val holder = call.thisObject as WidgetChatOverlay.TypingIndicatorViewHolder
                val model = call.args[0] as ChatTypingModel
                if (line?.get() !== holder) line = WeakReference(holder)
                lineModel = model
                showCount(holder, model)
            },
        )
        schedule(START_DELAY_MS)
    }

    override fun stop(context: Context) {
        timer.removeCallbacks(tick)
        QueueingNow.channelId = 0L
        val holder = line?.get()
        val model = lineModel
        line = null
        lineModel = null
        removeTap()
        // Once the hook is gone.
        if (holder != null && model != null)Utils.mainThread.post { if (!started) holder.configureUI(model) }
    }

    // region adding

    /** Whether the chat box's message goes to the queue. The way there clears the chat box once it was kept. */
    private fun sendToQueue(call: XC_MethodHook.MethodHookParam): Boolean {
        val listener = call.thisObject as `WidgetChatInput$configureSendListeners$7`
        val state = listener.`$viewState`
        val channelId = state.channelId
        if (state.isEditing || state.selectedThreadDraft != null || !state.ableToSendMessage) return false
        // Also behind messages that are still waiting, or it would go out before them.
        if (!state.isOnCooldown && channelId !in sending && waiting.count(me, channelId) == 0) return false
        val files = call.args[1] as List<*>
        if (files.isNotEmpty()) return false
        val autocomplete = WidgetChatInput.`access$getAutocomplete$p`(listener.`this$0`)
        if (autocomplete?.getApplicationCommandData(null) != null) return false

        // By reflection: Kotlin's own cast to a function type fails for Discord's functions.
        val done = `WidgetChatInput$configureSendListeners$7$1`::class.java.declaredConstructors[0].newInstance(listener, call.args[2])
        QueueingNow.channelId = channelId
        try {
            SEND.invoke(listener.`$trySend$3`, files, done)
        } finally {
            QueueingNow.channelId = 0L
        }
        return true
    }

    private fun keep(channelId: Long, text: String, mentions: List<User>): Boolean {
        val account = me
        if (waiting.count(account, channelId) >= MOST) {
            Utils.showToast("Only $MOST messages can wait in a channel")
            return false
        }
        val replies = pendingReplies
        val reply = replies.getPendingReply(channelId)?.let {
            val to = it.messageReference
            // Server, channel, message.
            WaitingMessage.Reply(to.b() ?: 0L, to.a() ?: channelId, to.c() ?: return@let null, it.shouldMention)
        }
        waiting.add(WaitingMessage(account, channelId, text, mentions.map { it.id }, reply), slowmodeEnd(channelId))
        if (reply != null) replies.onDeletePendingReply(channelId)
        if (!explained) {
            explained = true
            Utils.showToast("Your message is sent when the slowmode ends")
        }
        changed()
        return true
    }

    private fun longest(): Int =
        if (Sending.tier() == PremiumTier.TIER_2) SendUtils.MAX_MESSAGE_CHARACTER_COUNT_PREMIUM else SendUtils.MAX_MESSAGE_CHARACTER_COUNT

    // endregion

    // region sending

    /** When Discord last knew [channelId]'s slowmode to end, or 0. */
    private fun slowmodeEnd(channelId: Long): Long =
        (StoreSlowMode.`access$getMessageSendNextSendTimesSubject$p`(StoreStream.getSlowMode()).n0() as? Map<*, *>)?.get(channelId) as? Long ?: 0L

    private fun sendDue() {
        timer.removeCallbacks(tick)
        if (!started) return
        val account = me
        val now = now()
        var next = Long.MAX_VALUE
        for (channelId in waiting.waitingChannels(account)) {
            if (channelId in sending) continue
            waiting.waitUntil(channelId, slowmodeEnd(channelId))
            val at = waiting.sendsAt(channelId)
            if (at > now) {
                next = Math.min(next, at - now)
            } else if (waiting.isLate(channelId, now)) {
                waiting.hold(channelId)
                Utils.showToast("Queued messages weren't sent in time. Tap the line above the chat box to send them")
                changed()
            } else if (StoreStream.getChannels().getChannel(channelId) != null) {
                send(account, channelId)
            }
        }
        // The timer stands still while the phone sleeps, so it's never set for long.
        if (!waiting.isEmpty) schedule(Math.min(next, LONGEST_WAIT_MS))
    }

    private fun schedule(delay: Long) {
        timer.removeCallbacks(tick)
        timer.postDelayed(tick, Math.max(delay, 0L))
    }

    private fun send(account: Long, channelId: Long) {
        val message = waiting.take(account, channelId) ?: return
        sending.add(channelId)
        val people = StoreStream.getUsers().users
        val mentions = message.mentions.mapNotNull { people[it] }
        val author = StoreStream.getUsers().me
        changed()
        Utils.threadPool.execute {
            // Before it's sent, so it can't be sent twice when the app closes in between.
            write()
            try {
                val reply = message.reply
                StoreStream.getMessages().sendMessage(
                    channelId,
                    author,
                    message.text,
                    mentions,
                    null,
                    null,
                    reply?.let { MessageReference(it.server.takeIf { id -> id != 0L }, it.channelId, it.messageId) },
                    if (reply == null || reply.ping) {
                        null
                    } else {
                        // The last number marks the users and roles lists as left out.
                        MessageAllowedMentions(MessageAllowedMentionsTypes.values().asList(), null, null, false, 6)
                    },
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                ).subscribe(
                    RxUtils.createActionSubscriber(
                        { result: MessageResult -> Utils.mainThread.post { onResult(message, result) } },
                        { error: Throwable ->
                            logger.error("Couldn't send a queued message", error)
                            Utils.mainThread.post { onResult(message, null) }
                        },
                    ),
                )
            } catch (e: Throwable) {
                logger.error("Couldn't send a queued message", e)
                Utils.mainThread.post {
                    sending.remove(channelId)
                    waiting.putBack(message, now())
                    waiting.hold(channelId)
                    changed()
                }
            }
        }
    }

    /**
     * Discord keeps a message that failed in the chat, where tapping it tries again, so only one that came too early
     * for the slowmode goes back in the queue.
     */
    private fun onResult(message: WaitingMessage, result: MessageResult?) {
        val channelId = message.channelId
        // It can answer more than once.
        if (!sending.remove(channelId)) return
        // Discord has set the new slowmode by now.
        val end = Math.max(now(), slowmodeEnd(channelId))
        if (result is MessageResult.Slowmode) {
            message.refusals++
            removeFailed(message)
            waiting.putBack(message, end)
            if (message.refusals >= MOST_REFUSALS) {
                message.refusals = 0
                waiting.hold(channelId)
            }
        } else {
            waiting.sent(channelId, end)
            // Like when you can't write there anymore: the others would fail too.
            if (result == null || result is MessageResult.UnknownFailure) waiting.hold(channelId)
        }
        changed()
    }

    /** Takes the copy that Discord shows as failed out of the chat. */
    private fun removeFailed(message: WaitingMessage) {
        val store = StoreStream.getMessages()
        StoreMessages.`access$getDispatcher$p`(store).schedule {
            try {
                val failed = (localMessages.get(store) as StoreLocalMessagesHolder).flattenedMessages.lastOrNull {
                    it.channelId == message.channelId && it.isFailed && it.content == message.text
                }
                failed?.nonce?.let { store.deleteLocalMessage(message.channelId, it) }
            } catch (e: Throwable) {
                logger.error("Couldn't remove a message that came too early", e)
            }
        }
    }

    // endregion

    // region the page

    fun mine(): List<WaitingMessage> = waiting.of(me)

    fun isHeld(message: WaitingMessage) = waiting.isHeld(message.channelId)

    /** When [message] is sent if it's its channel's next one, or null. */
    fun sendsAt(message: WaitingMessage): Long? {
        val first = mine().firstOrNull { it.channelId == message.channelId }
        return if (first === message && message.channelId !in sending) waiting.sendsAt(message.channelId) else null
    }

    fun edit(message: WaitingMessage, text: String) {
        if (!waiting.has(message)) {
            Utils.showToast("This message was already sent")
            return
        }
        if (text.length > longest()) {
            Utils.showToast("Messages can have ${longest()} characters at most")
            return
        }
        message.text = text
        changed()
    }

    fun cancel(message: WaitingMessage) {
        if (!waiting.has(message)) {
            Utils.showToast("This message was already sent")
            return
        }
        waiting.remove(message)
        changed()
    }

    fun release(message: WaitingMessage) {
        waiting.release(message.channelId, now())
        changed()
    }

    fun showOn(page: QueuedMessagesPage?) {
        this.page = page?.let { WeakReference(it) }
    }

    // endregion

    /** Saves the queue and shows it as it is now. */
    private fun changed() {
        unsaved = waiting.save()
        Utils.threadPool.execute(::write)
        page?.get()?.refresh()
        if (!started) return
        val holder = line?.get()
        val model = lineModel
        if (holder != null && model != null) holder.configureUI(model)
        schedule(0L)
    }

    private fun showCount(holder: WidgetChatOverlay.TypingIndicatorViewHolder, model: ChatTypingModel) {
        val parts = bindingField.get(holder) as WidgetChatOverlayBinding
        val row = parts.c
        val channelId = StoreStream.getChannelsSelected().id
        val count = if (model is ChatTypingModel.Typing) waiting.count(me, channelId) else 0
        if (count == 0) {
            removeTap()
            return
        }
        val time = parts.e
        val left = (model as ChatTypingModel.Typing).cooldownSecs
        time.text = when {
            waiting.isHeld(channelId) -> "$count not sent, tap to see"
            left > 0 -> "$count queued · ${time.text}"
            else -> "$count queued"
        }
        time.visibility = View.VISIBLE
        // It's hidden once the slowmode was turned off and nobody types.
        row.visibility = View.VISIBLE
        if (tapped?.get() === row) return
        tapped = WeakReference(row)
        row.setOnClickListener { Utils.openPageWithProxy(it.context, QueuedMessagesPage(this)) }
    }

    /** Only when it's this fix's own. */
    private fun removeTap() {
        val row = tapped?.get()
        tapped = null
        row?.setOnClickListener(null)
        row?.isClickable = false
    }

    private fun load(context: Context) {
        if (loaded) return
        loaded = true
        val saved = SafeFile(File(context.applicationContext.filesDir, "fixes-slowmode-queue.json"))
        file = saved
        try {
            saved.read(waiting::load) { logger.error("The saved queue is damaged", it) }
        } catch (e: Throwable) {
            logger.error("Couldn't read the saved queue", e)
        }
    }

    private fun write() {
        synchronized(writing) {
            val text = unsaved ?: return
            unsaved = null
            try {
                file?.write(text)
            } catch (e: Exception) {
                logger.error("Couldn't save the queue", e)
            }
        }
    }

    private companion object {
        /** In one channel. */
        const val MOST = 20
        const val MOST_REFUSALS = 5
        const val START_DELAY_MS = 5_000L
        const val LONGEST_WAIT_MS = 30_000L

        /** Discord's function that sends what's in the chat box, by its untyped version. */
        val SEND by lazy {
            Class.forName("com.discord.widgets.chat.input.WidgetChatInput\$configureSendListeners\$3")
                .getDeclaredMethod("invoke", Any::class.java, Any::class.java)
        }
    }
}

private typealias WithFiles = com.discord.widgets.chat.MessageManager.AttachmentsRequest
