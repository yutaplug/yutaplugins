package com.github.yutaplug.fixes.pickertopbar

import android.content.Context
import android.view.View
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.input.expression.WidgetExpressionTray
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.google.android.material.appbar.AppBarLayout

/**
 * The tabs and search box above the chat box's emojis, GIFs and stickers scroll away with them, but any scroll back up
 * first pulled them in again ("enter always"). Without that flag they come back at the top of the list only.
 */
internal class PickerTopBarFix :
    Fix(
        "PickerTopBar",
        "Emoji picker's search bar",
        "Once you've scrolled down in the emoji, GIF and sticker picker, scrolling back up no longer brings back the tabs " +
            "and search bar first. They stay hidden until you're at the top, like in newer Discord.",
    ) {
    private val barId by lazy { Utils.getResId("expression_tray_toolbar", "id") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetExpressionTray::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call -> setFlags((call.thisObject as Fragment).view ?: call.args[0] as View, ONLY_AT_TOP) },
        )
        setEverywhere(ONLY_AT_TOP)
    }

    override fun stop(context: Context) = setEverywhere(DISCORDS)

    private fun setEverywhere(flags: Int) {
        Utils.mainThread.post {
            for (screen in OpenActivities.all()) setFlags(screen.window?.peekDecorView() ?: continue, flags)
        }
    }

    private fun setFlags(root: View, flags: Int) {
        val bar = root.findViewById<View>(barId) ?: return
        val params = bar.layoutParams as? AppBarLayout.LayoutParams ?: return
        if (params.scrollFlags == flags) return
        params.scrollFlags = flags
        // Set again, so the app bar works out anew how far it scrolls.
        bar.layoutParams = params
    }

    private companion object {
        const val ONLY_AT_TOP = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL
        const val DISCORDS = ONLY_AT_TOP or AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS
    }
}
