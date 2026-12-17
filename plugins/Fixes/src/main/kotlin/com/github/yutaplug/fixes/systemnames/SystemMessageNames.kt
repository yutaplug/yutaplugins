package com.github.yutaplug.fixes.systemnames

import android.content.Context
import android.text.Spanned
import com.aliucord.Utils
import com.discord.api.message.MessageTypes
import com.discord.api.user.User
import com.discord.models.message.Message
import com.discord.utilities.textprocessing.FontColorSpan

/** A person's name in a system message's text, from [start] to [end]. */
internal class SystemMessageName(val start: Int, val end: Int, val user: User)

/** Finds whose names a system message shows, and where. */
internal object SystemMessageNames {
    /** The messages with names in them. Role subscriptions (25) aren't here: Discord's name is tappable there. */
    private val namedTypes = setOf(
        MessageTypes.RECIPIENT_ADD,
        MessageTypes.RECIPIENT_REMOVE,
        MessageTypes.CHANNEL_NAME_CHANGE,
        MessageTypes.CHANNEL_ICON_CHANGE,
        MessageTypes.CHANNEL_PINNED_MESSAGE,
        MessageTypes.USER_JOIN,
        MessageTypes.USER_PREMIUM_GUILD_SUBSCRIPTION,
        MessageTypes.USER_PREMIUM_GUILD_SUBSCRIPTION_TIER_1,
        MessageTypes.USER_PREMIUM_GUILD_SUBSCRIPTION_TIER_2,
        MessageTypes.USER_PREMIUM_GUILD_SUBSCRIPTION_TIER_3,
        MessageTypes.CHANNEL_FOLLOW_ADD,
        MessageTypes.THREAD_CREATED,
    )

    /** The names in [shown], the text Discord made for [message]. */
    fun find(message: Message, shown: CharSequence?, context: Context): List<SystemMessageName> {
        if (message.type !in namedTypes || shown !is Spanned) return emptyList()
        // Discord gives the names, and nothing else in these messages, their role color.
        val colors = shown.getSpans(0, shown.length, FontColorSpan::class.java)
        if (colors.isEmpty()) return emptyList()
        colors.sortBy { shown.getSpanStart(it) }
        val people = peopleIn(message, colors.size, context)
        val names = ArrayList<SystemMessageName>(colors.size)
        colors.forEachIndexed { place, color ->
            val user = people.getOrNull(place) ?: return@forEachIndexed
            names.add(SystemMessageName(shown.getSpanStart(color), shown.getSpanEnd(color), user))
        }
        return names
    }

    /** Whose the message's [count] names are, in the order they're shown. */
    private fun peopleIn(message: Message, count: Int, context: Context): List<User?> {
        val author = message.author
        // One name is always the author's, also when someone left a group by themselves.
        if (count == 1) return listOf(author)
        val other = message.mentions?.firstOrNull()
        val wording = if (message.type == MessageTypes.RECIPIENT_ADD) "system_message_recipient_add" else "system_message_recipient_remove"
        // Some languages put the other person first. The text has each name's key in it.
        val template = context.getString(Utils.getResId(wording, "string"))
        val otherFirst = template.indexOf("(otherUsernameOnClick)") < template.indexOf("(usernameOnClick)")
        return if (otherFirst) listOf(other, author) else listOf(author, other)
    }
}
