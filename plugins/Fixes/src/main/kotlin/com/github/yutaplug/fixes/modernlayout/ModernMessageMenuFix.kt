package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import com.github.yutaplug.fixes.Fix

/** Newer Discord's look for the menu from holding a message ([MessageMenuCards]). */
internal class ModernMessageMenuFix :
    Fix(
        "ModernMessageMenu",
        "Modern message menu",
        "The menu from holding a message has its options on rounded cards, with the ones that delete or report in red " +
            "at the bottom. Works with Message menu: sort the options there while this is on, and the cards follow your order.",
    ) {
    override fun start(context: Context) = MessageMenuCards.start(this)

    override fun stop(context: Context) {}
}
