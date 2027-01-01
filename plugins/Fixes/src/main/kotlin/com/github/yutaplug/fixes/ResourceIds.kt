package com.github.yutaplug.fixes

import com.aliucord.Logger
import com.aliucord.Utils
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Function

/**
 * Takes the place of the map `Utils.getResId` keeps its ids in. Aliucord's is a plain [HashMap], though plugins look
 * ids up on every thread: when one thread added an id while another was looking one up, the second threw a
 * `ConcurrentModificationException` and the app crashed. It stays when Fixes stops, as all plugins gain from it.
 *
 * `getResId` only calls [computeIfAbsent], so that's all that's changed. No lock is held while Android looks an id up:
 * two threads may both look up the same one, and get the same answer.
 */
internal class ResourceIds : HashMap<String, Int>() {
    private val known = ConcurrentHashMap<String, Int>()

    override fun computeIfAbsent(key: String, mappingFunction: Function<in String, out Int>): Int {
        known[key]?.let { return it }
        val id = mappingFunction.apply(key)
        return known.putIfAbsent(key, id) ?: id
    }

    companion object {
        fun install() {
            try {
                val field = Utils::class.java.getDeclaredField("resIdCache").apply { isAccessible = true }
                // Not when it's been replaced already, or when Aliucord uses a safe map itself one day. The old ids
                // aren't copied: another thread may be adding one right now.
                if (field.get(Utils)?.javaClass == HashMap::class.java) field.set(Utils, ResourceIds())
            } catch (e: Throwable) {
                Logger("Fixes/ResourceIds").error("Couldn't make looking up resource ids safe", e)
            }
        }
    }
}
