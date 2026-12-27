package com.github.yutaplug.fixes.frecents

import com.github.yutaplug.fixes.ProtoMessage

/**
 * Keeps a list of used items (emojis, stickers, commands, apps) at the size Discord saves. It refuses a longer one
 * ("p.emojis can contain at most 100 items"), with everything saved together with it, so Discord's own clients leave
 * out the items that weren't used for the longest time.
 */
internal object RecentUses {
    /** The [max] of [entries] (a map's, each with its uses in the value's field 2) used last, in their old order. */
    fun newest(entries: List<ProtoMessage>, max: Int): List<ProtoMessage> {
        if (entries.size <= max) return entries
        val byLastUse = ArrayList<Pair<ProtoMessage, Long>>(entries.size)
        for (entry in entries) byLastUse.add(entry to lastUse(entry))
        byLastUse.sortWith(Comparator { a, b -> b.second.compareTo(a.second) })
        val kept = HashSet<ProtoMessage>()
        for (pair in byLastUse) {
            if (kept.size >= max) break
            kept.add(pair.first)
        }
        val out = ArrayList<ProtoMessage>(max)
        for (entry in entries) if (kept.contains(entry)) out.add(entry)
        return out
    }

    private fun lastUse(entry: ProtoMessage): Long {
        var last = 0L
        for (time in entry.child(2)?.numbers(2) ?: return 0L) if (time > last) last = time
        return last
    }
}
