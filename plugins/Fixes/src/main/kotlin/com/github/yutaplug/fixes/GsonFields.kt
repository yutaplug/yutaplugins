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
 * Adapters Gson built before the fix started aren't changed (Gson builds each type's adapter the first time it's
 * needed, which for messages, embeds and request bodies is after Fixes starts).
 */
internal class GsonFields(
    private val logger: Logger,
    /** Whether an adapter is the wanted type's, by the JSON names it reads. */
    private val matches: (Set<String>) -> Boolean,
    /** Adds or replaces fields in a copy of a matching adapter's fields. */
    private val change: (MutableMap<String, ReflectiveTypeAdapterFactory.a>) -> Unit,
) {
    /** Changed adapters, with the fields they had before. */
    private val changed = WeakHashMap<Any, Map<*, *>>()

    @Volatile private var on = false

    fun start(patcher: FixPatcher) {
        on = true
        patcher.patch(
            ReflectiveTypeAdapterFactory.Adapter::class.java.declaredConstructors.single(),
            Hook { call ->
                try {
                    install(call.thisObject)
                } catch (e: Throwable) {
                    logger.error("Couldn't add JSON fields", e)
                }
            },
        )
    }

    /** Puts every changed adapter's own fields back. */
    fun stop() {
        on = false
        synchronized(changed) {
            for ((adapter, fields) in changed) {
                try {
                    BOUND_FIELDS.set(adapter, fields)
                } catch (e: Throwable) {
                    logger.error("Couldn't restore JSON fields", e)
                }
            }
            changed.clear()
        }
    }

    private fun install(adapter: Any?) {
        if (!on || adapter !is ReflectiveTypeAdapterFactory.Adapter<*>) return
        val fields = BOUND_FIELDS.get(adapter) as? Map<*, *> ?: return
        @Suppress("UNCHECKED_CAST")
        if (!matches(fields.keys as Set<String>)) return
        synchronized(changed) {
            if (changed.containsKey(adapter)) return
            @Suppress("UNCHECKED_CAST")
            val copy = LinkedHashMap(fields as Map<String, ReflectiveTypeAdapterFactory.a>)
            change(copy)
            BOUND_FIELDS.set(adapter, copy)
            changed[adapter] = fields
            logger.verbose("Added JSON fields to the adapter with ${fields.keys}")
        }
    }

    companion object {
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
