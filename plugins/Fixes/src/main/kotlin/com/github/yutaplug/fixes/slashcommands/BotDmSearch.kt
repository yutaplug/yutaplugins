package com.github.yutaplug.fixes.slashcommands

import com.aliucord.patcher.Hook
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.discord.widgets.chat.input.autocomplete.AutocompleteViewModel
import com.github.yutaplug.fixes.FixPatcher

/**
 * Typing a command's name in a bot's DM: the chat box asks for matching commands everywhere but there (126.21 never
 * searches when the other person is a bot), so the list that opened with / disappeared at the first letter.
 * [SlashCommandsFix] answers the search as in any other DM.
 */
internal class BotDmSearch(private val patcher: FixPatcher) {
    private var channel = 0L
    private var asked = ""

    fun start() {
        // Once per change to the chat box's text, on the main thread.
        val int = Int::class.javaPrimitiveType
        patcher.patch(
            AutocompleteViewModel::class.java.getDeclaredMethod("onInputTextChanged", CharSequence::class.java, int, int, int),
            Hook { call ->
                val text = call.args[0] as CharSequence
                if (text.length < 2 || text[0] != '/') {
                    asked = ""
                } else {
                    search(call.thisObject as AutocompleteViewModel, nameIn(text))
                }
            },
        )
    }

    private fun search(model: AutocompleteViewModel, name: String) {
        val here = model.storeState?.channel ?: return
        if (name == asked && here.k() == channel) return
        asked = name
        channel = here.k()
        if (name.isEmpty() || ChannelUtils.a(here)?.isBot != true) return
        StoreStream.getApplicationCommands().requestApplicationCommandsQuery(0L, name)
    }

    /** What's typed of the command's name: the same characters Discord takes for one. */
    private fun nameIn(text: CharSequence): String {
        var end = 1
        while (end < text.length) {
            val char = text[end]
            if (!Character.isLetterOrDigit(char) && char != '-' && char != '_') break
            end++
        }
        return text.subSequence(1, end).toString()
    }
}
