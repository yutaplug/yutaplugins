package com.github.yutaplug.fixes.readonlychatbox

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.readonlykeyboard.FlexInputUpdates
import com.lytefast.flexinput.viewmodel.FlexInputState
import java.lang.ref.WeakReference

/**
 * In a channel you can't send messages in, 126.21 lays "You do not have permission to send messages in this channel"
 * (`cannot_send_text`) over the chat box on the theme's secondary background, and leaves the chat box (the +, gift and
 * other buttons, the text field and the send button) under it. A transparent theme's background shows them through
 * the message. While it's shown, this makes those three parts fully transparent, so only the message is seen; the
 * chat box keeps its height, and the message already takes every tap.
 *
 * Transparency instead of visibility: Discord sets the send button's visibility itself on every update.
 */
internal class HideReadOnlyChatBoxFix :
    Fix(
        "HideReadOnlyChatBox",
        "Hide chat box in read-only channels",
        "In channels you can't send messages in, only the \"You do not have permission\" message shows, without the " +
            "chat box's buttons and text field behind it. They showed through it with transparent themes.",
    ) {
    private val partIds by lazy {
        intArrayOf(
            Utils.getResId("left_btns_container", "id"),
            Utils.getResId("main_input_container", "id"),
            Utils.getResId("send_btn_container", "id"),
        )
    }

    /** The chat box whose parts are hidden now, if any, to show them again. */
    private var hidden: WeakReference<View>? = null

    override fun start(context: Context) {
        patcher.patch(
            FlexInputUpdates.configureUI,
            Hook { call ->
                val state = call.args[0] as? FlexInputState ?: return@Hook
                // Sending allowed (every keystroke): only work when there's something to show again.
                if (state.g && hidden == null) return@Hook
                try {
                    val root = FlexInputUpdates.fragmentOf(call.thisObject)?.view ?: return@Hook
                    setHidden(root, !state.g)
                } catch (e: Throwable) {
                    logger.error("Couldn't update the chat box", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        hidden?.get()?.let { setHidden(it, false) }
        hidden = null
    }

    private fun setHidden(root: View, hide: Boolean) {
        val alpha = if (hide) 0f else 1f
        for (id in partIds) root.findViewById<View>(id)?.alpha = alpha
        if (hide) {
            hidden = WeakReference(root)
        } else if (hidden?.get() === root || hidden?.get() == null) {
            hidden = null
        }
    }
}
