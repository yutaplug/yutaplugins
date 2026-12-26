package com.github.yutaplug.fixes.chatposition

/**
 * How many messages come after [readId] in a channel, also while an older part of its chat is loaded: then it stays what
 * it was when the newest messages were, plus what's sent and deleted since. Not thread safe.
 */
internal class UnreadTotal(private val readId: Long) {
    private var counted = 0
    private var newest = 0L

    /** Whether the newest messages were ever loaded. Until then [count] is only what's known to be there. */
    var isKnown = false
        private set

    /** Follows what's sent and deleted while the newest messages aren't loaded. */
    private var away: UnreadTally? = null

    val isAway: Boolean get() = away != null

    val count: Int get() = away?.count ?: counted

    /**
     * Counts [size] loaded messages, oldest first. [hasNewest] is whether Discord says they go up to the newest. It says
     * so a moment before they do when going back to the bottom, so they also have to reach the newest one seen before.
     */
    inline fun onLoaded(size: Int, hasNewest: Boolean, idAt: (Int) -> Long) {
        // Between two parts of the chat.
        if (size == 0) return
        var after = 0
        while (after < size && idAt(size - 1 - after) > readId) after++
        update(after, idAt(size - 1), hasNewest)
    }

    fun update(after: Int, last: Long, hasNewest: Boolean) {
        if (hasNewest && (away == null || last >= newest)) {
            isKnown = true
            away = null
            newest = last
            counted = after
        } else if (!isKnown) {
            // Something is unread, or there would be no bar.
            counted = Math.max(1, after)
        } else if (away == null) {
            away = UnreadTally(readId).apply { addPage(counted, newest, true) }
        }
    }

    fun onSent(id: Long) {
        away?.onSent(id)
    }

    fun onDeleted(id: Long) {
        away?.onDeleted(id)
    }
}
