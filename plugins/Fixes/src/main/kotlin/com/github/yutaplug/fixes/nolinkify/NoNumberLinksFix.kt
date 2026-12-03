package com.github.yutaplug.fixes.nolinkify

import android.content.Context
import android.text.util.Linkify
import android.widget.TextView
import com.aliucord.patcher.PreHook
import com.discord.utilities.view.text.LinkifiedTextView
import com.github.yutaplug.fixes.Fix

/**
 * Numbers aren't turned into blue phone number links anywhere. Discord asks Android to find emails and phone numbers
 * through a text view's auto link mask: chat messages and channel topics set it with `setAutoLinkMask` right before
 * their text goes in, and some `LinkifiedTextView`s get it from their layout (`android:autoLink="all"`). Phone numbers
 * are taken out of the mask in both places, so emails and links still work.
 *
 * Chat messages use Discord's own `com.discord.utilities.view.text.SimpleDraweeSpanTextView`, not Facebook's class of
 * the same name, which is why hooking the text setter of Facebook's one missed them.
 */
internal class NoNumberLinksFix :
    Fix(
        "NoLinkify",
        "No number highlighting",
        "Numbers in messages and channel topics aren't turned into blue phone number links. Links and emails still work.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            TextView::class.java.getDeclaredMethod("setAutoLinkMask", Int::class.javaPrimitiveType),
            PreHook { call ->
                val mask = call.args[0] as Int
                if (mask and Linkify.PHONE_NUMBERS != 0) call.args[0] = mask and Linkify.PHONE_NUMBERS.inv()
            },
        )
        patcher.patch(
            LinkifiedTextView::class.java.getDeclaredMethod(
                "setText",
                CharSequence::class.java,
                TextView.BufferType::class.java,
            ),
            PreHook { call -> withoutPhoneNumbers(call.thisObject as TextView) },
        )
    }

    private fun withoutPhoneNumbers(view: TextView) {
        val mask = view.autoLinkMask
        if (mask and Linkify.PHONE_NUMBERS != 0) view.autoLinkMask = mask and Linkify.PHONE_NUMBERS.inv()
    }

    override fun stop(context: Context) {}
}
