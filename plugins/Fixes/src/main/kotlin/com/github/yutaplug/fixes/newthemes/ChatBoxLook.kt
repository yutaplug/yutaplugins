package com.github.yutaplug.fixes.newthemes

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.github.yutaplug.fixes.FixPatcher
import com.lytefast.flexinput.fragment.FlexInputFragment

/**
 * 126.21 fills the chat box's rounded field and its round buttons (attach, gift) with the server list's color
 * (`colorBackgroundSecondaryAlt`), which the new themes make `background-base-lowest`: in Onyx that's black on the
 * black chat, so the box disappeared. Newer Discord gives them `chat-background-default` ([Surface.FIELD]), set here
 * as a tint over Discord's own shapes. Fixes' own buttons copied from the gift button (the voice message and Apps
 * buttons) call [dress] as they're made.
 */
internal object ChatBoxLook {
    /** The look's chat box color while New themes is recoloring the app (null when it isn't showing). */
    @Volatile var color: (() -> Int?)? = null

    private val ids by lazy {
        intArrayOf(
            Utils.getResId("main_input_container", "id"),
            Utils.getResId("gallery_btn", "id"),
            Utils.getResId("gift_btn", "id"),
        )
    }

    fun patch(patcher: FixPatcher, logger: Logger) {
        patcher.patch(
            FlexInputFragment::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook {
                try {
                    val root = it.args[0] as View
                    for (id in ids) if (id != 0) root.findViewById<View>(id)?.let { view -> dress(view) }
                } catch (e: Throwable) {
                    logger.error("Couldn't color the chat box", e)
                }
            },
        )
    }

    /** Gives [view]'s background (one of the chat box's shapes) the chat box color, when New themes is on. */
    fun dress(view: View) {
        val tint = color?.invoke() ?: return
        view.backgroundTintList = ColorStateList.valueOf(tint)
    }
}
