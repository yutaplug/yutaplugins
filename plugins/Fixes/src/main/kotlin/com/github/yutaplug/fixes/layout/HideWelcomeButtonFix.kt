package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.patcher.PreHook
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.Fix

/**
 * Hides the "Wave to say hi!" sticker button under join messages. Discord shows it when the message's chat entry
 * carries a welcome sticker (its `ctaData`), so the entry is made without one: the button stays hidden and its sticker
 * isn't loaded. Entries are made when the chat's messages change, so already loaded messages lose the button the next
 * time the chat is drawn again.
 */
internal class HideWelcomeButtonFix :
    Fix(
        "HideWelcomeButton",
        "Hide wave button on join messages",
        "Hides the \"Wave to say hi!\" sticker button under messages saying someone joined the server.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    override fun start(context: Context) {
        val build = MessageEntry::class.java.declaredConstructors.first { constructor ->
            val types = constructor.parameterTypes
            // The full constructor; the one with default arguments and `copy` both go through it.
            types.size == ARGS && types[CTA_ARG] == MessageEntry.CtaData::class.java
        }
        patcher.patch(build, PreHook { call -> if (call.args[CTA_ARG] != null) call.args[CTA_ARG] = null })
    }

    override fun stop(context: Context) {}

    private companion object {
        /** `MessageEntry(message, state, ..., ctaData, ...)`: the welcome sticker is the 15th argument. */
        const val CTA_ARG = 14
        const val ARGS = 16
    }
}
