package com.github.yutaplug.fixes.readonlykeyboard

import com.lytefast.flexinput.fragment.FlexInputFragment
import java.lang.reflect.Method

/**
 * The chat box's update: FlexInputFragment's configureUI, as the function reference Discord observes its view state
 * (`FlexInputState`, whose `g` is whether sending is allowed) with. It runs once per state change, so also as you type.
 */
internal object FlexInputUpdates {
    /** configureUI's function reference's invoke. */
    val configureUI: Method get() = invokeOf(inner("d"))

    /** handleEvent's function reference's invoke. */
    val handleEvent: Method get() = invokeOf(inner("e"))

    /** One of FlexInputFragment's synthetic nested classes, which Kotlin can't name. */
    private fun inner(name: String): Class<*> = Class.forName(FlexInputFragment::class.java.name + "$" + name)

    /**
     * A function reference's invoke. On the device R8 left only invoke(Object) (jadx shows a typed one that isn't
     * there), so it's found by name and parameter count, preferring a typed one if a build has it.
     */
    private fun invokeOf(type: Class<*>) = type.declaredMethods
        .filter { it.name == "invoke" && it.parameterTypes.size == 1 }
        .sortedBy { if (it.isBridge || it.parameterTypes[0] == Any::class.java) 1 else 0 }
        .first()

    /** The fragment a function reference points to (its receiver; the field's name differs on the device). */
    fun fragmentOf(reference: Any): FlexInputFragment? {
        var type: Class<*>? = reference.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(field.modifiers) || field.type.isPrimitive) continue
                field.isAccessible = true
                val value = field.get(reference)
                if (value is FlexInputFragment) return value
            }
            type = type.superclass
        }
        return null
    }
}
