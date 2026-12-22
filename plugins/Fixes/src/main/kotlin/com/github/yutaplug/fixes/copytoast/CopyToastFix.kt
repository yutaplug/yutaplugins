package com.github.yutaplug.fixes.copytoast

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.github.yutaplug.fixes.Fix
import b.a.d.m as Toasts

/**
 * Android 13 and later show their own message when an app copies something, and Google asks apps to stop showing one
 * there. 126.21 is older than that, so "Copied to clipboard" came up twice, in two sizes (Samsung's is a toast too).
 * All of Discord's copying goes through one helper, which copies and then shows the toast: here it only copies.
 */
internal class CopyToastFix :
    Fix(
        "CopyToast",
        "Copied message",
        "Fixes \"Copied to clipboard\" showing twice on Android 13 and newer, where Android shows it too.",
    ) {
    override fun start(context: Context) {
        if (!CopiedMessage.ANDROID_SHOWS_IT) return
        patcher.patch(
            Toasts::class.java,
            "b",
            arrayOf(Context::class.java, CharSequence::class.java, CharSequence::class.java),
            PreHook { call ->
                val clipboard = (call.args[0] as Context).getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    ?: return@PreHook
                clipboard.setPrimaryClip(ClipData.newPlainText("", call.args[1] as CharSequence))
                call.result = null
            },
        )
    }

    override fun stop(context: Context) {}
}

/** The toast after Fixes copies something itself. */
internal object CopiedMessage {
    @JvmField
    val ANDROID_SHOWS_IT = Build.VERSION.SDK_INT >= 33

    /** Shows [text], unless Android already says that something was copied. */
    fun show(text: String) {
        if (!ANDROID_SHOWS_IT) Utils.showToast(text)
    }
}
