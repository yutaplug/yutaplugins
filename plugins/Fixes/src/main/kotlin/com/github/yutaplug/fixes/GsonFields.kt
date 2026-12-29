package com.github.yutaplug.fixes

import com.aliucord.Logger
import com.aliucord.patcher.Hook
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import java.lang.reflect.Field
import java.util.WeakHashMap

/**
 * Adds or replaces JSON fields of Discord's Gson readers/writers, the safe way: once, when Gson builds the adapter of
 * a type (its constructor), by changing that adapter's map of fields. Never hook Gson's per-object `read`/`write`:
 * they run for every JSON object the app parses or writes, on every thread, and on Android 7 hooking them corrupted
 * the heap and crashed the app at startup (see CLAUDE.md).
 *
 * Gson builds each type's adapter once, the first time it's needed, so the adapters are remembered here for fixes that
 * start later or again. Those it built before any fix with JSON fields started can't be changed.
 *
 * Several fixes can change the same adapter (attachments have three). So its fields are always made again from Discord's
 * own and every running fix's: when each put back what it had found, turning one off dropped the others' fields until
 * the app restarted.
 */
internal class GsonFields(
    private val logger: Logger,
    /** Whether an adapter is the wanted type's, by the JSON names Discord's own fields read. */
    private val matches: (Set<String>) -> Boolean,
    /** Adds or replaces fields in a copy of a matching adapter's fields. */
    private val change: (MutableMap<String, ReflectiveTypeAdapterFactory.a>) -> Unit,
) {
    fun start(patcher: FixPatcher) {
        patcher.patch(
            ReflectiveTypeAdapterFactory.Adapter::class.java.declaredConstructors.single(),
            Hook { call ->
                val adapter = call.thisObject ?: return@Hook
                synchronized(running) {
                    // Each running fix's hook gets here; the first one adds every fix's fields.
                    if (seen.put(adapter, true) == null) setUp(adapter, logger)
                }
            },
        )
        synchronized(running) {
            if (this !in running) running.add(this)
            setUpMine()
        }
    }

    /** Takes this fix's fields out again. */
    fun stop() {
        synchronized(running) {
            running.remove(this)
            setUpMine()
        }
    }

    /** Sets up the adapters this fix wants fields in. */
    private fun setUpMine() {
        for (adapter in ArrayList(seen.keys)) {
            if (adapter != null && matches(fieldsOf(adapter)?.keys ?: continue)) setUp(adapter, logger)
        }
    }

    companion object {
        /** The fixes adding fields right now, in the order they started. Also the lock for what's below. */
        private val running = ArrayList<GsonFields>()

        /** Every adapter made while a fix was running. */
        private val seen = WeakHashMap<Any, Boolean>()

        /** Changed adapters, with Discord's own fields. */
        private val originals = WeakHashMap<Any, Map<String, ReflectiveTypeAdapterFactory.a>>()

        /** Discord's own fields of [adapter], without any fix's. */
        @Suppress("UNCHECKED_CAST")
        private fun fieldsOf(adapter: Any): Map<String, ReflectiveTypeAdapterFactory.a>? =
            originals[adapter] ?: BOUND_FIELDS.get(adapter) as? Map<String, ReflectiveTypeAdapterFactory.a>

        /** Gives [adapter] Discord's own fields and those of every running fix that wants some in it. */
        private fun setUp(adapter: Any, logger: Logger) {
            try {
                val own = fieldsOf(adapter) ?: return
                val copy = LinkedHashMap(own)
                var changed = false
                for (fix in running) {
                    if (!fix.matches(own.keys)) continue
                    try {
                        fix.change(copy)
                        changed = true
                    } catch (e: Throwable) {
                        fix.logger.error("Couldn't add JSON fields", e)
                    }
                }
                if (changed) {
                    originals[adapter] = own
                    BOUND_FIELDS.set(adapter, copy)
                    logger.verbose("Added JSON fields to the adapter with ${own.keys}")
                } else if (originals.remove(adapter) != null) {
                    BOUND_FIELDS.set(adapter, own)
                }
            } catch (e: Throwable) {
                logger.error("Couldn't set up JSON fields", e)
            }
        }

        /** An adapter's map of JSON name to field, found by type (R8 may rename it on the device). */
        val BOUND_FIELDS: Field = ReflectiveTypeAdapterFactory.Adapter::class.java.declaredFields
            .single { Map::class.java.isAssignableFrom(it.type) }
            .apply { isAccessible = true }
    }
}

/**
 * A map for extra fields read with [GsonFields], keyed by the object Gson read them into. Not a WeakHashMap: Discord's
 * API objects compare by content, and Discord parses the same message again and again (gateway updates, the chat's
 * reloads), so a weak map kept the first copy as its key and lost the entry once that copy was thrown away, while
 * an equal copy was still shown (link previews turned into an empty card). Holds the [limit] most recently used.
 */
internal fun <K, V> parsedExtras(limit: Int): MutableMap<K, V> = java.util.Collections.synchronizedMap(
    object : LinkedHashMap<K, V>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > limit
    },
)
