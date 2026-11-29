package com.github.yutaplug.fixes.componentsv2

import com.aliucord.patcher.InsteadHook
import com.discord.api.botuikit.ActionRowComponent
import com.github.yutaplug.fixes.Fix
import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.internal.bind.TypeAdapters
import com.google.gson.stream.JsonReader
import de.robv.android.xposed.XposedBridge
import org.json.JSONObject

/**
 * Keeps the components Discord 126.21 doesn't know (everything past action rows, buttons, string selects and text
 * inputs: Components v2 in messages, labels and the newer fields in forms) as [V2Component]s with their JSON,
 * instead of the empty "unknown" component Discord turns them into.
 *
 * One hook on Discord's component reader, shared by the fixes that need it ([use] / [release]): it's installed with
 * the first user's patcher, and moved to another user's when that one stops.
 */
internal object RawComponents {
    private val users = LinkedHashSet<Fix>()
    private var owner: Fix? = null

    @Synchronized
    fun use(fix: Fix) {
        users.add(fix)
        if (owner == null) install(fix)
    }

    /** Call from the fix's stop(); its own patcher then removes the hook if it held it. */
    @Synchronized
    fun release(fix: Fix) {
        users.remove(fix)
        if (owner !== fix) return
        owner = null
        users.firstOrNull()?.let { install(it) }
    }

    private fun install(fix: Fix) {
        owner = fix
        val adapter = Class.forName("com.discord.gsonutils.RuntimeTypeAdapterFactory\$1")
        // Found by type: R8 renamed them on the device.
        val fields = adapter.declaredFields.onEach { it.isAccessible = true }
        val fallback = fields.first { TypeAdapter::class.java.isAssignableFrom(it.type) }
        val maps = fields.filter { Map::class.java.isAssignableFrom(it.type) }
        fix.patcher.patch(
            adapter.getDeclaredMethod("read", JsonReader::class.java),
            InsteadHook { call ->
                // Its two maps: the adapters by type label, and by class. The class one says which reader this is.
                val values = maps.map { it.get(call.thisObject) as Map<*, *> }
                val byClass = values.firstOrNull { map -> map.keys.any { it is Class<*> } }
                if (byClass == null || !byClass.containsKey(ActionRowComponent::class.java)) {
                    return@InsteadHook XposedBridge.invokeOriginalMethod(call.method, call.thisObject, call.args)
                }
                val byLabel = values.firstOrNull { map -> map.keys.any { it is String } }
                // As Discord's reader does, but the types it doesn't know keep their JSON.
                val element = TypeAdapters.X.read(call.args[0] as JsonReader)
                val json = element.toString()
                val type = try {
                    JSONObject(json).optInt("type", 0)
                } catch (_: Exception) {
                    0
                }
                if (type > LAST_KNOWN) return@InsteadHook V2Component(type, json)
                val delegate = byLabel?.get(type.toString()) as TypeAdapter<*>?
                    ?: fallback.get(call.thisObject) as TypeAdapter<*>?
                    ?: throw JsonParseException("Unknown component type $type")
                delegate.fromJsonTree(element)
            },
        )
    }

    /** Text input (4): the last type 126.21 knows. */
    private const val LAST_KNOWN = 4
}
