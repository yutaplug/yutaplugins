package com.github.yutaplug.fixes.missingmessages

import com.aliucord.Logger
import com.aliucord.patcher.Hook
import com.discord.models.message.Message
import com.discord.stores.StoreMessages
import com.discord.stores.StoreMessagesHolder
import com.discord.stores.StoreMessagesLoader
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.github.yutaplug.fixes.FixPatcher

/**
 * Discord keeps each channel's last messages from earlier sessions, marked as stale until the channel is loaded again.
 * A jump to a message counts its channel as loaded before opening it, so that it isn't loaded twice, and then only
 * loads something when it doesn't have the message. With a stale copy it just scrolls there: the chat shows what was
 * saved, without what happened since. A reaction's notification opens its message this way, and the copy never had the
 * reaction.
 *
 * Here such a jump still scrolls to the copy, and then loads the messages around it like a jump to an unknown one.
 *
 * All of the hooks run once per jump, opened channel, or time the app is opened or left.
 */
internal class OldCopies(private val logger: Logger) {
    private val found = Class.forName("com.discord.stores.StoreMessagesLoader\$jumpToMessage\$5")
    private val target = Class.forName("com.discord.stores.StoreMessagesLoader\$jumpToMessage\$1")
    private val targetField = field(found, "\$handleTargetChannelSelected\$1")

    /** Given null, it loads the messages around the jump's target. */
    private val load = target.getDeclaredMethod("invoke", Message::class.java)

    private val holderField = field(StoreMessages::class.java, "holder")
    private val staleField = field(StoreMessagesHolder::class.java, "staleMessages")
    private val statesField = field(StoreMessagesLoader::class.java, "channelLoadedStates")
    private val backgroundedField = field(StoreMessagesLoader::class.java, "backgrounded")
    private val selectedField = field(StoreMessagesLoader::class.java, "selectedChannelId")

    /** A jump that can't load yet, since its channel isn't open or the app isn't in front. Stores' thread only. */
    private var waiting: Jump? = null

    private class Jump(val channel: Long, val message: Long)

    fun start(patcher: FixPatcher) {
        // Its typed invoke is small enough to be inlined into this one.
        patcher.patch(
            found.getDeclaredMethod("invoke", Any::class.java),
            Hook { call ->
                val message = call.args[0] as? Message ?: return@Hook
                val jump = targetField.get(call.thisObject)
                // After Discord's own scroll, which it queued just now.
                onStoreThread { check(jump, message) }
            },
        )
        patcher.patch(
            StoreMessagesLoader::class.java.getDeclaredMethod("handleChannelSelected", java.lang.Long.TYPE),
            Hook { goOn() },
        )
        patcher.patch(
            StoreMessagesLoader::class.java.getDeclaredMethod("handleBackgrounded", java.lang.Boolean.TYPE),
            Hook { call -> if (call.args[0] == false) goOn() },
        )
    }

    fun stop() = onStoreThread { waiting = null }

    private fun check(jump: Any?, message: Message) {
        waiting = null
        val channel = message.channelId
        if (!isStale(message.id)) return
        val loader = StoreStream.getMessagesLoader()
        if (!isReady(loader, channel)) {
            waiting = Jump(channel, message.id)
            return
        }
        // Otherwise Discord is about to load the channel itself, and this would get in its way.
        if (isCountedAsLoaded(loader, channel)) load.invoke(jump, null as Any?)
    }

    /** Jumps again once the channel is open and the app in front. */
    private fun goOn() = onStoreThread {
        val jump = waiting ?: return@onStoreThread
        val loader = StoreStream.getMessagesLoader()
        if (!isReady(loader, jump.channel)) return@onStoreThread
        waiting = null
        if (isStale(jump.message)) loader.jumpToMessage(jump.channel, jump.message)
    }

    private fun isReady(loader: StoreMessagesLoader, channel: Long) =
        selectedField.getLong(loader) == channel && !backgroundedField.getBoolean(loader)

    /** The holder and the loader change these under their own locks. */
    private fun isStale(message: Long): Boolean {
        val holder = holderField.get(StoreStream.getMessages()) as StoreMessagesHolder
        return synchronized(holder) { (staleField.get(holder) as Set<*>).contains(message) }
    }

    private fun isCountedAsLoaded(loader: StoreMessagesLoader, channel: Long): Boolean = synchronized(loader) {
        val state = (statesField.get(loader) as Map<*, *>)[channel] as? StoreMessagesLoader.ChannelLoadedState
        state?.isInitialMessagesLoaded == true
    }

    private fun onStoreThread(work: () -> Unit) {
        ChannelSelector.getInstance().dispatcher.schedule {
            try {
                work()
            } catch (e: Throwable) {
                logger.error("Couldn't load a message's newer version", e)
            }
        }
    }

    private fun field(type: Class<*>, name: String) = type.getDeclaredField(name).apply { isAccessible = true }
}
