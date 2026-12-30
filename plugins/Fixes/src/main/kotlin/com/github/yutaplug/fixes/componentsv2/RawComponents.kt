package com.github.yutaplug.fixes.componentsv2

import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.botuikit.ActionRowComponent
import com.discord.api.interaction.InteractionModalCreate
import com.discord.widgets.botuikit.ModalComponent
import com.github.yutaplug.fixes.Fix
import com.google.gson.JsonElement
import com.google.gson.TypeAdapter
import com.google.gson.internal.bind.TypeAdapters
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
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
        // Discord's polymorphic reader is built once per type (and Gson) with its adapters by type label and by class.
        // For components (the class map has ActionRowComponent), it's given a label map that also answers the types
        // 126.21 doesn't know, with an adapter keeping their JSON. No hook on read: it runs for every component (and
        // every other polymorphic object), and hooking such hot methods crashed Android 7 (see CLAUDE.md).
        val adapter = Class.forName("com.discord.gsonutils.RuntimeTypeAdapterFactory\$1")
        fix.patcher.patch(
            adapter.declaredConstructors.single(),
            PreHook { call ->
                val maps = call.args.withIndex().filter { it.value is Map<*, *> }
                val byClass = maps.firstOrNull { (_, map) -> (map as Map<*, *>).keys.any { it is Class<*> } } ?: return@PreHook
                val adapters = byClass.value as Map<*, *>
                if (!adapters.containsKey(ActionRowComponent::class.java)) return@PreHook
                val byLabel = maps.firstOrNull { (_, map) -> (map as Map<*, *>).keys.any { it is String } } ?: return@PreHook
                @Suppress("UNCHECKED_CAST")
                call.args[byLabel.index] = WithUnknownTypes(byLabel.value as Map<String, TypeAdapter<*>>)
                // Discord looks the adapter for writing up by class, and throws without one. BetterMessageLogger
                // writes messages this way to save them.
                call.args[byClass.index] = LinkedHashMap<Any?, Any?>(adapters).apply { put(V2Component::class.java, RawAdapter(0)) }
            },
        )
        // Forms go to their screen inside an Intent. Leaving a V2Component in there crashed the screen on some
        // phones (ClassNotFoundException), even with its writeReplace, so they're swapped for Discord's own
        // classes before the form is handed over. Forms restores them when the screen opens.
        fix.patcher.patch(
            ModalComponent.Options::class.java.getDeclaredConstructor(InteractionModalCreate::class.java),
            Hook { call ->
                try {
                    swapInside(call.args[0] ?: return@Hook)
                } catch (e: Throwable) {
                    fix.logger.error("Could not prepare a form", e)
                }
            },
        )
    }

    /** Replaces the [V2Component]s in [holder]'s component lists (the form's, and its rows') with their stand-ins. */
    private fun swapInside(holder: Any) {
        var type: Class<*>? = holder.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (!List::class.java.isAssignableFrom(field.type)) continue
                field.isAccessible = true
                val items = field.get(holder) as List<*>? ?: continue
                if (items.none { it is V2Component || it is ActionRowComponent }) continue
                val swapped = ArrayList<Any?>(items.size)
                for (item in items) {
                    if (item is ActionRowComponent) swapInside(item)
                    swapped.add(if (item is V2Component) item.standIn() else item)
                }
                field.set(holder, swapped)
            }
            type = type.superclass
        }
    }

    /** Discord's component adapters by type label, and for a type it doesn't know, one keeping its JSON. */
    private class WithUnknownTypes(known: Map<String, TypeAdapter<*>>) : LinkedHashMap<String, TypeAdapter<*>>(known) {
        override fun get(key: String): TypeAdapter<*>? {
            super.get(key)?.let { return it }
            val type = key.toIntOrNull() ?: return null
            return if (type > LAST_KNOWN) RawAdapter(type) else null
        }
    }

    /** Reads a component as a [V2Component] with its JSON (Discord's reader took `type` out of it first). */
    private class RawAdapter(private val type: Int) : TypeAdapter<V2Component>() {
        override fun read(reader: JsonReader): V2Component {
            val json = JSONObject(TypeAdapters.X.read(reader).toString())
            if (!json.has("type")) json.put("type", type)
            return V2Component(type, json.toString())
        }

        override fun write(writer: JsonWriter, value: V2Component?) {
            // f() is Gson.fromJson(String, Class) in Discord's renamed Gson.
            TypeAdapters.X.write(writer, PARSER.f(value?.json ?: "null", JsonElement::class.java))
        }
    }

    private val PARSER = com.google.gson.Gson()

    /** Text input (4): the last type 126.21 knows. */
    private const val LAST_KNOWN = 4
}
