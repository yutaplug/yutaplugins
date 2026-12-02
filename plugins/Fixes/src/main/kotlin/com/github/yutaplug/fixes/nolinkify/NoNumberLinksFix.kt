package com.github.yutaplug.fixes.nolinkify

import android.content.Context
import android.text.util.Linkify
import android.widget.TextView
import com.aliucord.patcher.PreHook
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.facebook.drawee.span.SimpleDraweeSpanTextView
import com.github.yutaplug.fixes.Fix

/**
 * Numbers in messages stay plain text instead of turning into blue phone number links. Discord asks Android to find
 * emails and phone numbers in a message (its text view's auto link mask, set right before the text goes in through
 * `setDraweeSpanStringBuilder`); phone numbers are taken out of that mask. Emails and links stay as they are.
 */
internal class NoNumberLinksFix :
    Fix(
        "NoLinkify",
        "No number highlighting",
        "Numbers in messages aren't turned into blue phone number links. Links and emails still work.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            SimpleDraweeSpanTextView::class.java.getDeclaredMethod("setDraweeSpanStringBuilder", DraweeSpanStringBuilder::class.java),
            PreHook { call ->
                val view = call.thisObject as TextView
                val mask = view.autoLinkMask
                if (mask and Linkify.PHONE_NUMBERS != 0) view.autoLinkMask = mask and Linkify.PHONE_NUMBERS.inv()
            },
        )
    }

    override fun stop(context: Context) {}
}
