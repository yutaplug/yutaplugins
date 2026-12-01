package com.github.yutaplug.fixes.layout

import android.content.Context
import android.view.View
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.github.yutaplug.fixes.Fix
import java.lang.reflect.Field

/**
 * Hides the Nitro gift button left of the chat box. Discord shows or hides it with the gallery button each time the
 * chat box's state changes (`FlexInputFragment$d.invoke`, given the `FlexInputState`), so it's hidden again right after.
 * Voice messages' mic button is a copy with its own id, so it isn't affected.
 */
internal class HideGiftButtonFix :
    Fix(
        "HideGiftButton",
        "Hide gift button",
        "Hides the Nitro gift button next to the chat box.",
    ) {
    override val alsoReplaces get() = listOf("LayoutController")

    private val giftId by lazy { Utils.getResId("gift_btn", "id") }
    private val expandId by lazy { Utils.getResId("expand_btn", "id") }
    private val galleryId by lazy { Utils.getResId("gallery_btn", "id") }

    override fun start(context: Context) {
        val stateHandler = Class.forName("com.lytefast.flexinput.fragment.FlexInputFragment\$d")
        // Its only invoke takes Object (the state); jadx shows a typed invoke(FlexInputState) that isn't in the dex.
        val update = stateHandler.getDeclaredMethod("invoke", Any::class.java)
        val fragmentField = fieldNamed(stateHandler, "receiver") ?: run {
            logger.warn("The chat box's fragment couldn't be found")
            return
        }
        patcher.patch(
            update,
            Hook { call ->
                val fragment = fragmentField.get(call.thisObject) as? Fragment ?: return@Hook
                val root = fragment.view ?: return@Hook
                root.findViewById<View>(giftId)?.visibility = View.GONE
                // While typing, Discord folds the attach (+) and gift buttons behind a ">" button. With the gift gone
                // that only hides the +, so the + stays instead.
                val expand = root.findViewById<View>(expandId) ?: return@Hook
                if (expand.visibility == View.VISIBLE) {
                    expand.visibility = View.GONE
                    root.findViewById<View>(galleryId)?.visibility = View.VISIBLE
                }
            },
        )
    }

    override fun stop(context: Context) {}

    /** The function reference's bound object (the fragment), a field of one of its superclasses. */
    private fun fieldNamed(type: Class<*>, name: String): Field? {
        var current: Class<*>? = type
        while (current != null) {
            try {
                return current.getDeclaredField(name).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }
}
