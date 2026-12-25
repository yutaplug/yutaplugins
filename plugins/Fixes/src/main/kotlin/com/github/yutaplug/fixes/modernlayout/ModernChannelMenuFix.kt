package com.github.yutaplug.fixes.modernlayout

import android.content.Context
import com.github.yutaplug.fixes.Fix

/** Newer Discord's look for the menu from holding a channel ([ChannelMenuCards]) or a thread ([ThreadMenuCards]). */
internal class ModernChannelMenuFix :
    Fix(
        "ModernChannelMenu",
        "Modern channel menu",
        "The menu from holding a channel or a thread has its options grouped on rounded cards, with newer Discord's icons " +
            "and names. Works with Channel menu and Thread menu: sort the options there while this is on, and the cards " +
            "follow your order.",
    ) {
    override fun start(context: Context) {
        ChannelMenuCards.start(this)
        ThreadMenuCards.start(this)
    }

    override fun stop(context: Context) {}
}
