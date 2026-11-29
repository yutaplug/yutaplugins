package com.github.yutaplug.fixes.readonlykeyboard

import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.github.yutaplug.fixes.Fix
import com.lytefast.flexinput.fragment.FlexInputFragment
import com.lytefast.flexinput.viewmodel.FlexInputState
import java.lang.ref.WeakReference

/**
 * In a channel you can't send messages in, Discord 126.21 shows "You do not have permission to send messages in
 * this channel" under the chat box but leaves the box itself working: it can still take focus, and the app's own
 * requests to show the keyboard (after closing a message's long-press menu, tapping the box, ...) still open it.
 *
 * While sending isn't allowed, the box here can't take focus, and requests to show the keyboard for it are dropped.
 * It's back to normal as soon as the chat box allows sending again (another channel, or the permission given).
 */
internal class ReadOnlyKeyboardFix :
    Fix(
        "ReadOnlyKeyboard",
        "Keyboard in read-only channels",
        "Stops the keyboard from opening in channels you can't send messages in, like after holding a message.",
    ) {
    /** The chat box this fix last locked, to unlock it when the fix is turned off. */
    private var locked: WeakReference<EditText>? = null

    override fun start(context: Context) {
        // FlexInputFragment's configureUI, as the function reference Discord observes its view state with.
        patcher.patch(
            invokeOf(inner("d")),
            Hook { call ->
                try {
                    val state = call.args[0] as? FlexInputState ?: return@Hook
                    val fragment = fragmentOf(call.thisObject) ?: return@Hook
                    setLocked(fragment.m ?: return@Hook, !state.g)
                } catch (e: Throwable) {
                    logger.error("Could not update the chat box", e)
                }
            },
        )
        // FlexInputFragment's handleEvent: the "show keyboard" event is the one of type c.
        patcher.patch(
            invokeOf(inner("e")),
            PreHook { call ->
                if (call.args[0] !is b.b.a.h.a.c) return@PreHook
                val input = fragmentOf(call.thisObject)?.m ?: return@PreHook
                // Null rather than Unit: Discord's renamed copy of kotlin.Unit has no INSTANCE field. Nothing reads it.
                if (!input.isFocusable) call.result = null
            },
        )
    }

    override fun stop(context: Context) {
        locked?.get()?.let { setLocked(it, false) }
        locked = null
    }

    private fun setLocked(input: EditText, lock: Boolean) {
        if (input.isFocusable == !lock && input.isFocusableInTouchMode == !lock) return
        input.isFocusable = !lock
        input.isFocusableInTouchMode = !lock
        if (lock) {
            locked = WeakReference(input)
            if (input.hasFocus()) input.clearFocus()
            (input.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager?)
                ?.hideSoftInputFromWindow(input.windowToken, 0)
        } else if (locked?.get() === input) {
            locked = null
        }
    }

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
    private fun fragmentOf(reference: Any): FlexInputFragment? {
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
