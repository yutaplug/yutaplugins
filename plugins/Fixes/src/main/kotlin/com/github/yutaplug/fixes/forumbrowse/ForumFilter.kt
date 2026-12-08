package com.github.yutaplug.fixes.forumbrowse

import com.discord.api.channel.Channel

/** What one forum's list is narrowed to and sorted by, and the search's posts so far. Main thread only. */
internal class ForumFilter {
    var query = ""
    val tags = LinkedHashSet<Long>()
    var matchAll = false
    var byCreation = false

    /** Posts from Discord's search, while [searching]. */
    val found = ArrayList<Channel>()
    var hasMore = false
    var loading = false

    /** Counts searches, so an answer to one that was replaced is dropped. */
    var generation = 0

    /** The list should go back to its top when it's next shown. */
    var toTop = false

    /** A title or tags to look for: then the list is Discord's search instead of the loaded posts. */
    val searching: Boolean get() = query.trim().isNotEmpty() || tags.isNotEmpty()

    class Snapshot(val query: String, val tags: List<Long>, val matchAll: Boolean, val byCreation: Boolean)

    fun snapshot() = Snapshot(query, tags.toList(), matchAll, byCreation)
}
