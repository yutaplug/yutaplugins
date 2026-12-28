package com.github.yutaplug.fixes.quickbar

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.fragment.app.FragmentManager
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.models.message.Message
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.messagemenu.MenuFix
import com.github.yutaplug.fixes.messagemenu.MessageRows
import java.lang.ref.WeakReference

/**
 * Taps one row of the message menu without showing the menu: the real one is opened out of sight, so its rows, also
 * other plugins', do exactly what they do there. It stays open until what the row opened (a question, a page) is done,
 * as that may still need it.
 */
internal class MenuTap(private val key: String, private val menu: MenuFix?) {
    private var sheet: WeakReference<WidgetChatListActions>? = null
    private var done = false

    /** [text] is what the menu would copy. */
    fun open(manager: FragmentManager, message: Message, text: CharSequence): Boolean {
        val opened = WidgetChatListActions()
        opened.arguments = Bundle().apply {
            putLong("INTENT_EXTRA_MESSAGE_CHANNEL_ID", message.channelId)
            putLong("INTENT_EXTRA_MESSAGE_ID", message.id)
            putCharSequence("INTENT_EXTRA_MESSAGE_CONTENT", text)
            putInt("INTENT_EXTRA_TYPE", 0)
        }
        sheet = WeakReference(opened)
        // A tag of its own: holding a message, or another action, still opens a menu while this one isn't closed yet.
        opened.show(manager, TAG + SystemClock.uptimeMillis())
        // Its window is there now and wasn't drawn yet.
        manager.executePendingTransactions()
        val window = opened.dialog?.window
        if (window == null) {
            sheet = null
            return false
        }
        window.decorView.alpha = 0f
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        Utils.mainThread.postDelayed({ if (!done) giveUp() }, LONGEST_WAIT)
        return true
    }

    /** The menu's rows are set up. A plugin may still show its row a moment later, so it's looked for until [giveUp]. */
    fun onSetUp(ready: WidgetChatListActions) {
        if (ready === sheet?.get()) tap()
    }

    private fun tap() {
        val opened = sheet?.get() ?: return
        if (done) return
        val list = MessageRows.listOf(opened) ?: return
        var i = 0
        while (i < list.childCount) {
            val row = list.getChildAt(i++)
            if (MessageRows.isTop(row) || MessageRows.keyOf(row) != key) continue
            // Hidden from the menu by the user, but not by whoever made it.
            if (row.visibility != View.VISIBLE && menu?.isPutAway(list, row) != true) continue
            done = true
            try {
                row.performClick()
            } catch (e: Throwable) {
                logger.error("Couldn't tap $key", e)
            }
            closeLater(WeakReference(opened), WeakReference(opened.activity), MOST_CHECKS)
            return
        }
    }

    private fun giveUp() {
        tap()
        if (done) return
        done = true
        Utils.showToast("That isn't available on this message")
        sheet?.get()?.let { close(it) }
    }

    /** Once the chat is in front again. The menu itself can't be, as its window takes no focus. */
    private fun closeLater(ref: WeakReference<WidgetChatListActions>, screen: WeakReference<Activity>, checks: Int) {
        Utils.mainThread.postDelayed({
            val opened = ref.get()
            if (opened == null || !opened.isAdded) return@postDelayed
            if (checks > 0 && screen.get()?.hasWindowFocus() == false) closeLater(ref, screen, checks - 1) else close(opened)
        }, CHECK_EVERY)
    }

    private fun close(opened: WidgetChatListActions) {
        try {
            if (opened.isAdded) opened.dismissAllowingStateLoss()
        } catch (e: Throwable) {
            logger.error("Couldn't close the menu", e)
        }
    }

    private companion object {
        const val TAG = "FixesQuickBarMenu"
        const val LONGEST_WAIT = 1200L
        const val CHECK_EVERY = 1500L
        const val MOST_CHECKS = 200
        val logger = Logger("Fixes/QuickBar")
    }
}
