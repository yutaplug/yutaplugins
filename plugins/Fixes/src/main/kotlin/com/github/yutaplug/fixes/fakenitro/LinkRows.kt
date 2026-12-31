package com.github.yutaplug.fixes.fakenitro

import com.aliucord.Logger
import com.discord.api.message.embed.MessageEmbed
import com.discord.api.sticker.StickerPartial
import com.discord.models.message.Message
import com.discord.utilities.message.LocalMessageCreatorsKt
import com.discord.widgets.chat.list.model.WidgetChatListModelMessages
import com.github.yutaplug.fixes.FixPatcher
import de.robv.android.xposed.XC_MethodHook

/**
 * Shows messages that link to emojis or stickers as if they had them: the chat's rows are made from a changed copy of
 * the message, so Discord draws them itself (big emojis, stickers, no picture of the link below). Its stored message
 * stays as it was sent. Messages without [marker] in their text, so nearly all, are only searched for it.
 */
internal class LinkRows(private val marker: String, private val logger: Logger, private val change: Change) {
    fun interface Change {
        /** A changed copy of the message, or null to leave it. */
        fun of(message: Message): Message?
    }

    private class Done(val from: Message, val changed: Message?)

    /** By message id. Rows are made on Discord's background threads, so only used under its own lock. */
    private val done = object : LinkedHashMap<Long, Done>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Done>?) = size > MOST_KEPT
    }

    /** Leaves the messages as they were sent, so their links and pictures show like for people without the option. */
    @Volatile var asSent = false

    fun start(patcher: FixPatcher) {
        val build = WidgetChatListModelMessages.Companion::class.java.declaredMethods.first { it.name == "getMessageItems" }
        val at = build.parameterTypes.indexOf(Message::class.java)
        patcher.patch(
            build,
            // Last: Edit messages locally looks for the text as it was sent.
            object : XC_MethodHook(PRIORITY_LOWEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    if (asSent) return
                    val message = call.args[at] as? Message ?: return
                    if (message.content?.contains(marker) != true) return
                    try {
                        changed(message)?.let { call.args[at] = it }
                    } catch (e: Throwable) {
                        logger.error("Couldn't show a message's links as what they are", e)
                    }
                }
            },
        )
    }

    fun stop() = synchronized(done) { done.clear() }

    private fun changed(message: Message): Message? = synchronized(done) {
        val known = done[message.id]
        if (known != null && known.from === message) return known.changed
        val changed = change.of(message)
        done[message.id] = Done(message, changed)
        changed
    }

    companion object {
        private const val MOST_KEPT = 200

        private val contentField = field("content")
        private val embedsField = field("embeds")
        private val stickersField = field("stickerItems")

        private fun field(name: String) = Message::class.java.getDeclaredField(name).apply { isAccessible = true }

        /** A copy of [message] with [content], without the embeds of links that have one of [gone] in them. */
        fun copy(message: Message, content: String, gone: Collection<String>, stickers: List<StickerPartial>): Message {
            val copy = LocalMessageCreatorsKt.createWithReactions(message, LinkedHashMap(message.reactionsMap))
            contentField.set(copy, content)
            val embeds = message.embeds
            if (embeds != null) embedsField.set(copy, embeds.filterNot { embed -> isPicture(embed) && gone.any { embed.l()!!.contains(it) } })
            if (stickers.isNotEmpty()) stickersField.set(copy, (message.stickerItems ?: emptyList()) + stickers)
            return copy
        }

        /** Whether it's only a link's picture, not something a bot wrote. */
        private fun isPicture(embed: MessageEmbed) = embed.l() != null && embed.j() == null && embed.c() == null
    }
}
