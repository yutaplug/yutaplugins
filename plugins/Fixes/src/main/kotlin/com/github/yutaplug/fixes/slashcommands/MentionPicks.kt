package com.github.yutaplug.fixes.slashcommands

import com.aliucord.patcher.Hook
import com.discord.models.commands.ApplicationCommandOption
import com.discord.widgets.chat.input.autocomplete.AutocompleteModelUtils
import com.discord.widgets.chat.input.models.MentionToken
import com.github.yutaplug.fixes.FixPatcher

/**
 * Picking a person, channel or emoji from the suggestions at the start of a command's text option (`text:@na`) also
 * replaced the option's name: Discord takes `text:` off the word it looks up, but still says the word starts there,
 * and the pick replaces everything from that place on. The option was gone, and what was picked ended up in the
 * option before it.
 */
internal class MentionPicks(private val patcher: FixPatcher) {
    fun start() {
        // Once per change to the text or the cursor while the cursor is in a command's option.
        patcher.patch(
            AutocompleteModelUtils::class.java.getDeclaredMethod(
                "getCommandAutocompleteToken",
                CharSequence::class.java,
                IntRange::class.java,
                ApplicationCommandOption::class.java,
                Boolean::class.javaPrimitiveType,
                Map::class.java,
                Map::class.java,
            ),
            Hook { call ->
                // Only text and whole number options: for the others, Discord replaces the option's value.
                if (call.args[3] != true) return@Hook
                val found = call.result as? MentionToken ?: return@Hook
                // The word always ends at the cursor.
                val start = (call.args[1] as IntRange).first - found.token.length
                if (start <= found.startIndex) return@Hook
                call.result = MentionToken(found.leadingIdentifier, found.token, found.isAtStart, start)
            },
        )
    }
}
