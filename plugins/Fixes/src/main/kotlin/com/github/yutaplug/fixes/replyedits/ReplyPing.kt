package com.github.yutaplug.fixes.replyedits

/** Tells whether a reply pings without knowing who it replies to. */
internal object ReplyPing {
    /** A reply's ping puts its person in the message's mentions, though the text doesn't mention them. */
    fun isOn(text: String?, mentioned: List<Long>?): Boolean =
        mentioned != null && mentioned.any { id -> text == null || !(text.contains("<@$id>") || text.contains("<@!$id>")) }
}
