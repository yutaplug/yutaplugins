package com.github.yutaplug.fixes.chatposition

/**
 * Counts the messages after [readId], from pages of them (oldest first) and from what's sent and deleted meanwhile.
 * A message can come both ways, and is counted once. Not thread safe.
 */
internal class UnreadTally(private val readId: Long) {
    /** How many messages the pages had, and the newest of them. */
    private var paged = 0
    var newestPaged = readId
        private set

    /** Messages sent since, that no page had. */
    private val sent = HashSet<Long>()

    /** Whether the last page is in. Until then [count] is only what's known to be there. */
    var isComplete = false
        private set

    val count: Int get() = if (isComplete) paged + sent.size else paged

    /** Adds a page of [size] messages, the newest being [newest]. */
    fun addPage(size: Int, newest: Long, isLast: Boolean) {
        paged += size
        if (size > 0 && newest > newestPaged) newestPaged = newest
        val each = sent.iterator()
        while (each.hasNext()) if (each.next() <= newestPaged) each.remove()
        isComplete = isLast
    }

    fun onSent(id: Long) {
        if (id <= newestPaged) return
        sent.add(id)
        // They only have to be told apart from the ones in pages still to come.
        if (isComplete && sent.size >= MOST_KEPT) {
            paged += sent.size
            for (each in sent) if (each > newestPaged) newestPaged = each
            sent.clear()
        }
    }

    fun onDeleted(id: Long) {
        // One that's in neither is still to come, and won't be in its page.
        if (!sent.remove(id) && id > readId && id <= newestPaged && paged > 0) paged--
    }

    private companion object {
        const val MOST_KEPT = 200
    }
}
