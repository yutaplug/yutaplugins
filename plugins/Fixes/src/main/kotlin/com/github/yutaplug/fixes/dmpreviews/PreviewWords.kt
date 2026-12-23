package com.github.yutaplug.fixes.dmpreviews

import java.util.regex.Pattern

/** The words of a DM's preview that don't come from Discord. Only values in and out, so it's unit tested. */
internal object PreviewWords {
    /** More than fits on one line of any phone, so a long message isn't parsed whole for it. */
    private const val MOST_LETTERS = 240

    private val SPACES: Pattern = Pattern.compile("\\s+")
    private val ONLY_LINK: Pattern = Pattern.compile("https?://\\S+")

    /** What Discord's parser does something with. Text without any of it is shown as it is. */
    private const val MARKUP = "*_~|`<>[]()\\:@#/"

    /** Message types with a line of their own in the chat (docs.discord.food, "Message Type"), for private channels. */
    private const val ADDED = 1
    private const val REMOVED = 2
    private const val CALL = 3
    private const val RENAMED = 4
    private const val NEW_ICON = 5
    private const val PINNED = 6

    /** [text] on one line, no longer than what can be seen. */
    fun oneLine(text: String): String {
        val start = text.trim()
        val part = if (start.length <= MOST_LETTERS) {
            start
        } else {
            // Never half of an emoji.
            val end = if (Character.isHighSurrogate(start[MOST_LETTERS - 1])) MOST_LETTERS - 1 else MOST_LETTERS
            start.substring(0, end)
        }
        return SPACES.matcher(part).replaceAll(" ")
    }

    fun hasMarkup(text: String): Boolean {
        for (letter in text) if (MARKUP.indexOf(letter) >= 0 || letter.code > 0x2000) return true
        return false
    }

    fun isOnlyLink(text: String): Boolean = ONLY_LINK.matcher(text.trim()).matches()

    /** What was sent, for a message with only files. */
    fun files(images: Int, videos: Int, others: Int): String? {
        val all = images + videos + others
        return when {
            all == 0 -> null
            images == all -> if (all == 1) "Sent an image" else "Sent $all images"
            videos == all -> if (all == 1) "Sent a video" else "Sent $all videos"
            else -> if (all == 1) "Sent a file" else "Sent $all files"
        }
    }

    /** The whole line for a message Discord wrote itself, or null for any other. [other] is who it was done to. */
    fun system(type: Int, author: String, other: String?, isSelf: Boolean): String? = when (type) {
        ADDED -> "$author added ${other ?: "someone"} to the group."
        REMOVED -> if (isSelf || other == null) "$author left the group." else "$author removed $other from the group."
        CALL -> "$author started a call."
        RENAMED -> "$author changed the group name."
        NEW_ICON -> "$author changed the group icon."
        PINNED -> "$author pinned a message."
        else -> null
    }
}
