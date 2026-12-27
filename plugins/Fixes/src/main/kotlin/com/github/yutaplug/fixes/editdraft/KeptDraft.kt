package com.github.yutaplug.fixes.editdraft

/**
 * What was typed in the chat box before an edit took its place. Only one message can be edited at a time, in the whole
 * app. [save] stores a channel's text as Discord does when you leave it, for a channel that isn't open now.
 */
internal class KeptDraft(private val save: (channel: Long, text: String) -> Unit) {
    private class Kept(val channel: Long, val text: String, var message: Long)

    private var kept: Kept? = null

    /** [message] is about to be edited in the chat box of [channel], which still has [typed] in it. */
    fun editStarts(message: Long, channel: Long, typed: String) {
        val before = kept
        if (before != null) {
            // Discord sets the text of an edit again when its message changes.
            if (before.message == message) return
            // From one edit to another: what's in the chat box is the other edit's text.
            if (before.channel == channel) {
                before.message = message
                return
            }
            save(before.channel, before.text)
        }
        kept = Kept(channel, typed, message)
    }

    /** The edit was sent or cancelled while [channel] is open. Returns the text to put back in its chat box, if any. */
    fun editEnds(channel: Long): String? {
        val before = kept ?: return null
        kept = null
        if (before.channel == channel) return before.text.takeIf { it.isNotEmpty() }
        // Leaving a channel saves what's in its chat box, so the edit's text is there now. Also replaced when nothing
        // was typed, or that text would wait there as a new message.
        save(before.channel, before.text)
        return null
    }

    fun forget() {
        kept = null
    }
}
