package com.github.yutaplug.fixes.messagemenu

/** Where a row of a menu goes, and what putting it there is called. */
internal enum class Place(val title: String, val action: String) {
    MENU("In the menu", "Show in the menu"),
    MORE("Behind Show more", "Put behind Show more"),
    HIDDEN("Hidden", "Hide"),
}

/** The order of the menu's rows, without any views. */
internal object MenuOrder {
    /** What a divider's key starts with: one between two rows starts a new card. */
    const val DIVIDER = "divider:"

    fun isDivider(key: String) = key.startsWith(DIVIDER)

    /** The number of each row's card in [order]: a new one starts at every divider and in another [placeOf]. */
    fun numberCards(order: List<String>, placeOf: (String) -> Int): Map<String, Int> {
        val cards = HashMap<String, Int>()
        var card = 0
        var before = -1
        for (key in order) {
            val place = placeOf(key)
            if (isDivider(key) || place != before) card++
            before = place
            if (!isDivider(key)) cards[key] = card
        }
        return cards
    }

    /** [rows] without dividers that have no row above or under them in their [placeOf]. */
    fun withoutSpareDividers(rows: List<String>, placeOf: (String) -> Int): List<String> {
        val kept = ArrayList<String>(rows.size)
        var divider: String? = null
        for (key in rows) {
            if (isDivider(key)) {
                divider = key
                continue
            }
            val above = kept.lastOrNull()
            if (divider != null && above != null && placeOf(above) == placeOf(key) && placeOf(divider) == placeOf(key)) kept.add(divider)
            divider = null
            kept.add(key)
        }
        return kept
    }

    /**
     * [saved] with the rows of [shown] it doesn't have yet, each right after the row above it in the menu: a row a
     * plugin adds later stays where the plugin put it. Rows that aren't [inMenu] don't count as the row above: one
     * under a hidden row would otherwise follow it out of its place.
     */
    fun merge(saved: List<String>, shown: List<String>, inMenu: (String) -> Boolean = { true }): List<String> {
        val all = ArrayList(saved)
        val have = HashSet(saved)
        var at = 0
        for (key in shown) {
            if (have.add(key)) all.add(at, key)
            if (inMenu(key)) at = all.indexOf(key) + 1
        }
        return all
    }

    /**
     * The positions of the menu's rows in the order to show them. [keys] are the rows as they are now; one without a
     * key (nothing to tell it by) stays under the row above it. Rows with the same key keep their order.
     */
    fun sort(keys: List<String?>, order: List<String>): List<Int> {
        val rank = HashMap<String, Int>()
        for (key in order) rank[key] = rank.size
        val ranks = ArrayList<Int>(keys.size)
        val positions = ArrayList<Int>(keys.size)
        for (key in keys) {
            positions.add(ranks.size)
            ranks.add(if (key == null) ranks.lastOrNull() ?: -1 else rank[key] ?: order.size)
        }
        return positions.sortedBy { ranks[it] }
    }

    /**
     * The card each of a menu's rows was on before there were dividers, given the cards they belong to ([own], from the top) in the user's
     * order. As many rows as possible stay on their own card, with the cards in their usual order; a row moved away from
     * its card is on the one it was put in, so an order never splits a card in two.
     */
    fun cardsOf(own: List<Int>): List<Int> {
        val size = own.size
        // The longest run of rows whose cards only go down: how long it is up to each row, and the row before it there.
        val length = IntArray(size)
        val before = IntArray(size)
        var last = -1
        var i = 0
        while (i < size) {
            length[i] = 1
            before[i] = -1
            var j = 0
            while (j < i) {
                if (own[j] <= own[i] && length[j] + 1 > length[i]) {
                    length[i] = length[j] + 1
                    before[i] = j
                }
                j++
            }
            if (last < 0 || length[i] > length[last]) last = i
            i++
        }
        val stays = BooleanArray(size)
        while (last >= 0) {
            stays[last] = true
            last = before[last]
        }
        // Moved above the first card: on that one.
        var card = 0
        i = 0
        while (i < size) {
            if (stays[i]) {
                card = own[i]
                break
            }
            i++
        }
        val cards = ArrayList<Int>(size)
        i = 0
        while (i < size) {
            if (stays[i]) card = own[i]
            cards.add(card)
            i++
        }
        return cards
    }
}
