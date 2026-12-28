package com.github.yutaplug.fixes.newemojis

import java.util.regex.Pattern

/**
 * Discord's pattern for plain text in a message, which ends before the next emoji. Discord's own only ends before
 * characters above U+FFFF. A few emojis start with a lower one and go on with a higher one, like a heart joined with a
 * bandage or a hand with a skin tone: after text, their first part was taken as text and the rest as another emoji.
 */
internal object EmojiText {
    /** A symbol that's joined with another one (U+200D) or has a skin tone. */
    private const val LONGER_EMOJI = "[\\u2190-\\u2bff]\\ufe0f?(?:\\u200d|[\\x{1f3fb}-\\x{1f3ff}])"

    val PATTERN: Pattern =
        Pattern.compile("^[\\s\\S]+?(?=[^0-9A-Za-z\\s\\u00c0-\\uffff]|$LONGER_EMOJI|\\n| {2,}\\n|\\w+:\\S|$)")
}
