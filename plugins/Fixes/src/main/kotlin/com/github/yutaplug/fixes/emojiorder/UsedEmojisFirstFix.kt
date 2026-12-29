package com.github.yutaplug.fixes.emojiorder

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.ModelEmojiUnicode
import com.discord.stores.StoreEmoji
import com.discord.stores.StoreStream
import com.discord.utilities.frecency.FrecencyTracker
import com.discord.widgets.chat.input.autocomplete.Autocompletable
import com.discord.widgets.chat.input.autocomplete.AutocompleteModelUtils
import com.discord.widgets.chat.input.autocomplete.AutocompleteViewModel
import com.discord.widgets.chat.input.autocomplete.EmojiAutocompletable
import com.discord.widgets.chat.input.autocomplete.LeadingIdentifier
import com.discord.widgets.chat.input.models.MentionToken
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.frecents.EmojiKeys
import com.github.yutaplug.fixes.frecents.FrecencyStore
import com.github.yutaplug.fixes.frecents.FrecencyView

/**
 * Discord lists the emojis that match what's typed after a `:` by name. Here the ones you use most come first, and the
 * rest stay as they were. Only the matches are sorted, once each time the text changes: the sorted sets with every
 * emoji, which also decide what a typed name is sent as, aren't touched.
 */
internal class UsedEmojisFirstFix :
    Fix(
        "UsedEmojisFirst",
        "Most used emojis first in suggestions",
        "When you type an emoji's name, like :smile, the matching emojis you use most are at the top of the " +
            "suggestions. With \"Synced favorites and recents\" on, it goes by what you use on all your devices.",
    ) {
    /** The places of the used emojis, and what they were made from. */
    private class Ranks(val account: FrecencyView?, val local: Collection<*>?, val places: Map<String, Int>)

    @Volatile private var ranks: Ranks? = null

    private val localUses by lazy {
        StoreEmoji::class.java.getDeclaredField("frecency").apply { isAccessible = true }
            .get(StoreStream.getEmojis()) as FrecencyTracker<*>
    }

    override fun start(context: Context) {
        patcher.patch(
            AutocompleteModelUtils::class.java.declaredMethods.first { it.name == "filterMentionsFromToken" },
            Hook { call ->
                if ((call.args[0] as MentionToken).leadingIdentifier != LeadingIdentifier.EMOJI_AND_STICKERS) return@Hook
                val matches = call.result as? List<*> ?: return@Hook
                if (matches.size < 2) return@Hook
                try {
                    usedFirst(matches)?.let { call.result = it }
                } catch (e: Throwable) {
                    logger.error("Couldn't sort the emoji suggestions", e)
                }
            },
        )
        // Discord only counts emojis picked in the emoji picker and reactions.
        patcher.patch(
            AutocompleteViewModel::class.java.getDeclaredMethod("selectAutocompleteItem", Autocompletable::class.java),
            Hook { call ->
                (call.args[0] as? EmojiAutocompletable)?.let { StoreStream.getEmojis().onEmojiUsed(it.emoji) }
            },
        )
    }

    override fun stop(context: Context) {
        ranks = null
    }

    /** Null when none of them were used. */
    private fun usedFirst(matches: List<*>): List<Any?>? {
        val places = places()
        if (places.isEmpty()) return null
        val used = ArrayList<Pair<Int, Any?>>()
        val rest = ArrayList<Any?>(matches.size)
        for (match in matches) {
            val place = (match as? EmojiAutocompletable)?.let { places[keyOf(it.emoji)] }
            if (place == null) rest.add(match) else used.add(place to match)
        }
        if (used.isEmpty()) return null
        used.sortWith(Comparator { a, b -> a.first.compareTo(b.first) })
        val sorted = ArrayList<Any?>(matches.size)
        for (pair in used) sorted.add(pair.second)
        sorted.addAll(rest)
        return sorted
    }

    /** Your account's most used emojis when they're loaded, then those used on this phone. Kept until either changes. */
    private fun places(): Map<String, Int> {
        val account = FrecencyStore.view
        // The same list until another emoji is used.
        val local = localUses.getSortedKeys(System.currentTimeMillis())
        ranks?.let { if (it.account === account && it.local === local) return it.places }
        val places = HashMap<String, Int>()
        val add = { uniqueId: String? ->
            val key = uniqueId?.let { EmojiKeys.keyOf(it) }?.let { withoutTone(it) }
            if (key != null && !places.containsKey(key)) places[key] = places.size
        }
        account?.recentEmojis?.forEach { add(EmojiKeys.uniqueIdOf(it)) }
        for (uniqueId in local) add(uniqueId as? String)
        ranks = Ranks(account, local, places)
        return places
    }

    private fun keyOf(emoji: Emoji): String =
        if (emoji is ModelEmojiUnicode) withoutTone(emoji.firstName) else emoji.uniqueId

    /** The suggestions have each emoji once, in whichever skin tone. */
    private fun withoutTone(name: String): String {
        val tone = name.indexOf("_tone")
        return if (tone > 0) name.substring(0, tone) else name
    }
}
