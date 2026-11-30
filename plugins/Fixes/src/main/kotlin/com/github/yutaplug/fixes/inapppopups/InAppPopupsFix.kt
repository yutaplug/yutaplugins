package com.github.yutaplug.fixes.inapppopups

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.widgets.notice.NoticePopup
import com.github.yutaplug.fixes.Fix
import java.util.concurrent.ConcurrentHashMap

/**
 * Discord's popups at the top of the screen (in-app message notifications, from servers and DMs, and its other
 * notices) time their auto-close with a ValueAnimator. With Battery saver or "Remove animations" on, that animator ends
 * at once, so the popup closes as soon as it opens. And on touch-down Discord stops the countdown by ending it, which
 * closes the popup and drops its click before the finger lifts, so tapping one never opens the message.
 *
 * Each popup is given no auto-close period (so Discord makes no animator, and a tap goes through to its click), and
 * is closed after the same period by a Handler timer instead, once it's actually on screen.
 */
internal class InAppPopupsFix :
    Fix(
        "InAppPopupsFix",
        "In-app notifications",
        "Fixes the notifications shown at the top of the screen while you use the app: tapping one opens the " +
            "message, and they no longer close right away with Battery saver or animations turned off.",
    ) {
    private val main = Handler(Looper.getMainLooper())

    /** Auto-close periods taken away from popups not shown yet, by notice name. */
    private val periods = ConcurrentHashMap<String, Int>()

    /** The popup on screen that a timer will close. Closing closes every popup, so only the newest one's timer runs. */
    private var showing: String? = null
    private val close = Runnable {
        val name = showing ?: return@Runnable
        showing = null
        try {
            // NoticePopup's private dismiss(String), through its synthetic accessor (Kotlin can't call those directly).
            NoticePopup::class.java.getDeclaredMethod("access\$dismiss", NoticePopup::class.java, String::class.java)
                .invoke(null, NoticePopup.INSTANCE, name)
        } catch (e: Throwable) {
            logger.error("Couldn't close the popup", e)
        }
    }

    override fun start(context: Context) {
        patcher.patch(
            NoticePopup::class.java.getDeclaredMethod(
                "enqueue",
                String::class.java, CharSequence::class.java, CharSequence::class.java, CharSequence::class.java,
                android.graphics.drawable.Drawable::class.java, String::class.java, android.graphics.drawable.Drawable::class.java,
                List::class.java, String::class.java, Integer::class.java, android.graphics.drawable.Drawable::class.java,
                Integer::class.java, List::class.java, Function1::class.java, Function1::class.java,
            ),
            PreHook { call ->
                val seconds = call.args[PERIOD_ARG] as? Int ?: return@PreHook
                periods[call.args[0] as String] = seconds
                call.args[PERIOD_ARG] = null
            },
        )

        // Discord's display function for a queued popup; true when it was shown. (jadx calls it invoke2.)
        val display = Class.forName("com.discord.widgets.notice.NoticePopup\$enqueue\$notice\$1")
        val nameField = display.getDeclaredField("\$noticeName").apply { isAccessible = true }
        patcher.patch(
            display.getDeclaredMethod("invoke", FragmentActivity::class.java),
            Hook { call ->
                if (call.result != true) return@Hook
                val name = nameField.get(call.thisObject) as? String ?: return@Hook
                val seconds = periods.remove(name) ?: return@Hook
                main.removeCallbacks(close)
                showing = name
                main.postDelayed(close, seconds * 1000L)
            },
        )
    }

    override fun stop(context: Context) {
        main.removeCallbacks(close)
        showing = null
        periods.clear()
    }

    private companion object {
        /** enqueue's auto-close period in seconds (null: stays until dismissed). */
        const val PERIOD_ARG = 11
    }
}
