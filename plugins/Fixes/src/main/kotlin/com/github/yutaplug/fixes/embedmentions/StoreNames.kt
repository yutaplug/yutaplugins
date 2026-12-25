package com.github.yutaplug.fixes.embedmentions

/**
 * A map that looks each id up when it's asked for, so an embed without mentions costs nothing and its row doesn't keep
 * an old copy of a store's data. Mentions only ask for single ids, so it lists none.
 */
internal class StoreNames<V : Any>(private val find: (Long) -> V?) : java.util.AbstractMap<Long, V>() {
    override val entries: MutableSet<MutableMap.MutableEntry<Long, V>> get() = HashSet()

    override fun get(key: Long): V? = find(key)

    override fun containsKey(key: Long): Boolean = find(key) != null
}
