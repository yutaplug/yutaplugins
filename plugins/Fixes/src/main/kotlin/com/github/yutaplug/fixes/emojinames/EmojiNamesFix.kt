package com.github.yutaplug.fixes.emojinames

import android.content.Context
import com.aliucord.patcher.InsteadHook
import com.discord.models.domain.emoji.EmojiSet
import com.discord.widgets.chat.input.autocomplete.Autocompletable
import com.discord.widgets.chat.input.autocomplete.AutocompletableComparator
import com.discord.widgets.chat.input.autocomplete.EmojiAutocompletable
import com.discord.widgets.chat.input.autocomplete.LeadingIdentifier
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Method
import java.util.Collections
import java.util.TreeSet

/**
 * Typed `:name:` emojis are turned into emojis on sending by looking them up among the chat box's emoji suggestions.
 * Discord 126.21 keeps those suggestions in a sorted set whose order compares names in lower case, and a sorted set
 * drops anything that compares equal to an entry it has. So of `:Cat:` and `:cat:` (or a server's `:smile:` and the
 * built-in one), only one stayed, and typing the other was sent as plain text.
 *
 * The suggestions are sorted into those sets each time the chat's channel or its emojis, members, channels or
 * commands change: every emoji you can use, sorted twice (once in the emoji source, once when the four sources are
 * merged), so tens of thousands of comparisons per channel switch. Hooking the comparison itself made each of them go
 * through the hook, which slowed down switching channels and servers. Instead, the two places that make those sets
 * (once per update each) are replaced with ones that use [order]: Discord's own comparison, with emojis it calls equal
 * kept apart.
 */
internal class EmojiNamesFix :
    Fix(
        "FixEmotes",
        "Emojis with the same name",
        "Fixes typed emojis like :Cat: being sent as text when another emoji has the same name with other capitals " +
            "(:cat:), or the same name as a built-in emoji.",
    ) {
    override fun start(context: Context) {
        // The emoji source's set: EmojiAutocompletableSource$observeEmojiAutocompletables$1.call(EmojiSet, Boolean).
        patcher.patch(
            callOf(
                "com.discord.widgets.chat.input.autocomplete.sources.EmojiAutocompletableSource\$observeEmojiAutocompletables\$1",
                2,
            ),
            InsteadHook { call ->
                val emojis = call.args[0] as EmojiSet
                val animated = call.args[1] as? Boolean ?: true
                Collections.singletonMap(LeadingIdentifier.EMOJI_AND_STICKERS, suggestionsOf(emojis, animated))
            },
        )
        // The four sources (commands, emojis, channels, users) merged into one set per leading character. Its real
        // name ends in $1$1; jadx shows it as $1$AnonymousClass1, which doesn't exist in the app.
        patcher.patch(
            callOf(
                "com.discord.widgets.chat.input.autocomplete.ChatInputAutocompletables\$observeChannelAutocompletables\$1\$1",
                4,
            ),
            InsteadHook { call -> merged(call.args) },
        )
    }

    override fun stop(context: Context) {}

    /**
     * The `call` Rx invokes: the bridge taking objects when Kotlin made one (it calls the typed one, which ART could
     * inline into it), else the only one.
     */
    private fun callOf(className: String, params: Int): Method {
        val calls = Class.forName(className).declaredMethods.filter { it.name == "call" && it.parameterTypes.size == params }
        return calls.firstOrNull { it.isBridge } ?: calls.first()
    }

    /** Every built-in emoji and every available server emoji, as Discord's emoji source lists them. */
    private fun suggestionsOf(emojis: EmojiSet, animated: Boolean): TreeSet<Autocompletable> {
        val suggestions = TreeSet<Autocompletable>(order)
        for (category in emojis.unicodeEmojis.values) {
            for (emoji in category ?: continue) suggestions.add(EmojiAutocompletable(emoji, animated))
        }
        for (server in emojis.customEmojis.values) {
            for (emoji in server ?: continue) if (emoji.isAvailable) suggestions.add(EmojiAutocompletable(emoji, animated))
        }
        return suggestions
    }

    /**
     * The sources' sets merged by leading character, in the sources' order, like Discord's `merge`. A set already
     * sorted by [order] (the emoji one) is copied over without comparing anything.
     */
    private fun merged(sources: Array<Any?>): Map<LeadingIdentifier, Set<Autocompletable>> {
        val merged = LinkedHashMap<LeadingIdentifier, TreeSet<Autocompletable>>()
        for (source in sources) {
            val byLeading = source as? Map<*, *> ?: continue
            for (entry in byLeading.entries) {
                val leading = entry.key as? LeadingIdentifier ?: continue
                val set = merged[leading] ?: TreeSet<Autocompletable>(order).also { merged[leading] = it }
                @Suppress("UNCHECKED_CAST")
                (entry.value as? Collection<Autocompletable>)?.let { set.addAll(it) }
            }
        }
        return merged
    }

    private companion object {
        val discords = AutocompletableComparator()

        /** Discord's order; emojis whose names match in lower case go by exact name, then by which emoji they are. */
        val order = Comparator<Autocompletable> { first, second ->
            val byDiscord = discords.compare(first, second)
            if (byDiscord != 0 || first !is EmojiAutocompletable || second !is EmojiAutocompletable) return@Comparator byDiscord
            val one = first.emoji
            val other = second.emoji
            if (one === other) return@Comparator 0
            val byName = one.firstName.compareTo(other.firstName)
            if (byName != 0) byName else one.uniqueId.compareTo(other.uniqueId)
        }
    }
}
