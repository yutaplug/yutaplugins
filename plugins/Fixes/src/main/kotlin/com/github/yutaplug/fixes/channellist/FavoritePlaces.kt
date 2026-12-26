package com.github.yutaplug.fixes.channellist

import com.discord.api.channel.Channel
import com.github.yutaplug.fixes.ProtoMessage

/**
 * Where newer Discord's Favorites shows a favorite: the id of its category of favorites ([category], 0 for none), and
 * its place among all favorites ([position]).
 */
internal class FavoritePlace(val category: Long, val position: Int)

/** A category made in newer Discord's Favorites. */
internal class FavoriteCategory(val id: Long, val name: String)

/** How the account's Favorites are arranged: its categories from top to bottom, and each channel's place by its id. */
internal class FavoriteLayout(val categories: List<FavoriteCategory>, val places: Map<Long, FavoritePlace>) {
    /**
     * One server's favorites as a single list, in the order the Favorites server has them from top to bottom: the ones
     * in no category, then category by category, each with voice channels last. Ones without a place come after the
     * first part, in the server's order.
     */
    fun inOneList(channels: List<Channel>): List<Channel> {
        val categoryOrder = HashMap<Long, Int>()
        for (category in categories) categoryOrder[category.id] = categoryOrder.size + 1
        return channels.sortedWith(
            compareBy<Channel>(
                { categoryOrder[places[it.k()]?.category ?: 0L] ?: 0 },
                { if (places.containsKey(it.k())) 0 else 1 },
                { if (it.D() in FavoritesServer.VOICE_TYPES) 1 else 0 },
                { places[it.k()]?.position ?: it.w() },
            ),
        )
    }

    private class Saved(val id: Long, val name: String, val position: Long, val parentId: Long)

    companion object {
        val EMPTY = FavoriteLayout(emptyList(), emptyMap())

        /** FavoriteChannelType: a category of favorites. */
        private const val CATEGORY_TYPE = 2L

        /**
         * Reads the account's `favorites` settings section. Entries with the same position keep the order they're
         * saved in, like in Discord's own sorting. A favorite whose category doesn't exist counts as being in none.
         */
        fun of(favorites: ProtoMessage): FavoriteLayout {
            val channels = ArrayList<Saved>()
            val categories = ArrayList<Saved>()
            for (pair in favorites.children(1)) {
                val id = pair.fixed64(1) ?: continue
                val value = pair.child(2) ?: ProtoMessage.EMPTY
                val saved = Saved(id, value.text(1) ?: "", value.number(3) ?: 0L, value.fixed64(4) ?: 0L)
                if (value.number(2) == CATEGORY_TYPE) categories.add(saved) else channels.add(saved)
            }

            val known = HashSet<Long>()
            for (category in categories) known.add(category.id)
            val places = HashMap<Long, FavoritePlace>()
            for (channel in channels.sortedBy { it.position }) {
                places[channel.id] = FavoritePlace(if (channel.parentId in known) channel.parentId else 0L, places.size)
            }
            return FavoriteLayout(categories.sortedBy { it.position }.map { FavoriteCategory(it.id, it.name) }, places)
        }
    }
}
