package com.github.yutaplug.fixes.reactionwidth

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.views.ReactionView
import com.github.yutaplug.fixes.Fix

/**
 * A reaction has two counters in a `TextSwitcher`, to slide from one number to the next, and the switcher is as wide as
 * the wider one, also while that one is hidden. A reaction reused for another message only gets the visible counter's
 * number set, so the hidden one keeps an old, maybe longer one, and leaves an empty space after a "1". The switcher is
 * told to measure only the counter it shows.
 */
internal class ReactionWidthFix :
    Fix(
        "ReactionWidth",
        "Reaction width",
        "Reactions are only as wide as their number needs. Some had an empty space after it, left from a longer number " +
            "on another message.",
    ) {
    private val counterId by lazy { Utils.getResId("counter_text_switcher", "id") }

    override fun start(context: Context) {
        // Once for each reaction made (rows reuse them), and every other constructor calls this one.
        patcher.patch(
            ReactionView::class.java.getDeclaredConstructor(
                Context::class.java,
                AttributeSet::class.java,
                Integer.TYPE,
                Integer.TYPE,
            ),
            Hook { call ->
                (call.thisObject as ReactionView).findViewById<FrameLayout>(counterId)?.measureAllChildren = false
            },
        )
    }

    override fun stop(context: Context) {}
}
