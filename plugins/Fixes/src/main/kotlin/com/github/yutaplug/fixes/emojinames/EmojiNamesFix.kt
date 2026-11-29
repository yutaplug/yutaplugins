package com.github.yutaplug.fixes.emojinames

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.input.autocomplete.AutocompletableComparator
import com.discord.widgets.chat.input.autocomplete.EmojiAutocompletable
import com.github.yutaplug.fixes.Fix

/**
 * Typed `:name:` emojis are turned into emojis on sending by looking them up among the chat box's emoji suggestions.
 * Discord 126.21 keeps those suggestions in a sorted set whose order compares names in lower case, and a sorted set
 * drops anything that compares equal to an entry it has. So of `:Cat:` and `:cat:` (or a server's `:smile:` and the
 * built-in one), only one stayed, and typing the other was sent as plain text.
 *
 * Emojis whose names only differ in capitals (or that share a name) are now kept apart, still sorted as before.
 */
internal class EmojiNamesFix :
    Fix(
        "FixEmotes",
        "Emojis with the same name",
        "Fixes typed emojis like :Cat: being sent as text when another emoji has the same name with other capitals " +
            "(:cat:), or the same name as a built-in emoji.",
    ) {
    override fun start(context: Context) {
        // The typed compare, not the bridge compare(Object, Object), which calls it.
        val compare = AutocompletableComparator::class.java.declaredMethods
            .filter { it.name == "compare" && it.parameterTypes.size == 2 }
            .sortedBy { if (it.isBridge || it.parameterTypes[0] == Any::class.java) 1 else 0 }
            .first()
        patcher.patch(
            compare,
            Hook { call ->
                if (call.result != 0) return@Hook
                val first = call.args[0] as? EmojiAutocompletable ?: return@Hook
                val second = call.args[1] as? EmojiAutocompletable ?: return@Hook
                if (first.emoji === second.emoji) return@Hook
                try {
                    // Same name in lower case: by the exact name, then by which emoji it is.
                    val byName = first.emoji.firstName.compareTo(second.emoji.firstName)
                    call.result = if (byName != 0) byName else first.emoji.uniqueId.compareTo(second.emoji.uniqueId)
                } catch (e: Throwable) {
                    logger.error("Could not order two emojis", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}
}
