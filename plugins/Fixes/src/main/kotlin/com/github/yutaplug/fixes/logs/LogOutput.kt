package com.github.yutaplug.fixes.logs

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.aliucord.Logger
import com.aliucord.Utils
import com.github.yutaplug.fixes.copytoast.CopiedMessage

/** Where a finished log text goes: the share sheet, a file in Downloads, or the clipboard. Secrets are hidden first. */
internal object LogOutput {
    private val log = Logger("Fixes/Logs")

    /** The clipboard's limit differs per phone; it starts here and halves until the text fits. */
    private const val CLIPBOARD_START = 120_000
    private const val CLIPBOARD_SMALLEST = 8_000

    /** Builds the text with [make] off the main thread, then opens the share sheet from [activity]. */
    fun share(activity: Activity?, stem: String, make: () -> String) {
        val context = (activity ?: Utils.appActivity).applicationContext
        produce({ AppLog.shareIntent(context, LogSecrets.hide(make()), stem) }) { intent ->
            (activity ?: Utils.appActivity).startActivity(intent)
        }
    }

    fun save(context: Context, stem: String, make: () -> String) {
        val app = context.applicationContext
        produce({ AppLog.save(app, LogSecrets.hide(make()), stem) }) { name -> Utils.showToast("Saved to Downloads/$name", true) }
    }

    /** As much of the end of the text as the clipboard takes; the toast says when it's only the newest part. */
    fun copy(context: Context, label: String, make: () -> String) {
        val app = context.applicationContext
        produce({ LogSecrets.hide(make()) }) { text ->
            val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            var size = Math.min(text.length, CLIPBOARD_START)
            while (true) {
                try {
                    clipboard.setPrimaryClip(ClipData.newPlainText(label, text.substring(text.length - size)))
                    if (size == text.length) {
                        CopiedMessage.show("Copied")
                    } else {
                        Utils.showToast("Copied the newest part (all of it is too big for the clipboard)")
                    }
                    return@produce
                } catch (e: Throwable) {
                    if (size <= CLIPBOARD_SMALLEST) throw e
                    size /= 2
                }
            }
        }
    }

    /** One record, as it is, for a row's copy button. Main thread. */
    fun copyOne(context: Context, record: LogRecord) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Log entry", LogSecrets.hide(record.text())))
            CopiedMessage.show("Copied")
        } catch (e: Throwable) {
            Utils.showToast("Couldn't copy it: ${e.message ?: e.javaClass.simpleName}", true)
        }
    }

    /** [work] on a background thread, then [finish] with its result on the main thread; a failure shows a toast. */
    private fun <T> produce(work: () -> T, finish: (T) -> Unit) {
        Utils.showToast("Preparing the log...")
        Utils.threadPool.execute {
            val outcome: Any? = try {
                Ready(work())
            } catch (e: Throwable) {
                e
            }
            Utils.mainThread.post {
                try {
                    if (outcome is Throwable) throw outcome
                    @Suppress("UNCHECKED_CAST")
                    finish((outcome as Ready<T>).value)
                } catch (e: Throwable) {
                    log.error("Couldn't hand the log over", e)
                    Utils.showToast("That didn't work: ${e.message ?: e.javaClass.simpleName}", true)
                }
            }
        }
    }

    private class Ready<T>(val value: T)
}
