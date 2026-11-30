package com.github.yutaplug.fixes

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.discord.views.CheckedSetting
import java.lang.ref.WeakReference

/**
 * At startup, asks which enabled plugins to disable so the Fixes options replacing them can run: Discord's
 * confirm dialog with a switch per plugin, all off. The options whose plugins stay enabled stay off.
 *
 * It waits until a screen has stayed in front for a moment, since Discord relaunches its first screen soon after
 * startup (a dialog on it would be lost), and asks again if its screen closes before it was answered.
 */
internal object ReplacePluginsDialog {
    /** A plugin to ask about, and the option that replaces it. */
    class Choice(val plugin: String, val replacedBy: String)

    private class Request(val choices: List<Choice>, val onAnswer: (disable: Set<String>, kept: Set<String>) -> Unit) {
        var dialog: ConfirmDialog? = null
        var host: WeakReference<Activity>? = null
        var candidate: WeakReference<Activity>? = null
        var candidateSince = 0L
        var answered = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var request: Request? = null
    private val tick = Runnable { check() }

    /** Asks about [choices]; [onAnswer] gets the plugins to disable and the ones the user kept. */
    fun ask(choices: List<Choice>, onAnswer: (disable: Set<String>, kept: Set<String>) -> Unit) {
        handler.post {
            request = Request(choices, onAnswer)
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
    }

    fun cancel() {
        handler.removeCallbacks(tick)
        request?.dialog?.let { if (it.isAdded) it.dismissAllowingStateLoss() }
        request = null
    }

    private fun check() {
        val req = request ?: return
        if (req.answered) {
            request = null
            return
        }
        val host = req.host?.get()
        if (host != null && !host.isFinishing && !host.isDestroyed) {
            // Closed without an answer (back or a tap outside): asked again next time Discord starts.
            if (req.dialog?.isAdded != true) {
                request = null
                return
            }
            handler.postDelayed(tick, 1000L)
            return
        }
        req.host = null
        val front = OpenActivities.front() as? FragmentActivity
        if (front == null || front.isFinishing || front.isDestroyed || !front.hasWindowFocus()) {
            req.candidate = null
        } else if (req.candidate?.get() !== front) {
            req.candidate = WeakReference(front)
            req.candidateSince = SystemClock.uptimeMillis()
        } else if (SystemClock.uptimeMillis() - req.candidateSince >= 1500L) {
            show(front, req)
        }
        handler.postDelayed(tick, 500L)
    }

    private fun show(activity: FragmentActivity, req: Request) {
        val chosen = LinkedHashSet<String>()
        val dialog = ConfirmDialog()
        fun answer(disable: Set<String>) {
            if (req.answered) return
            req.answered = true
            dialog.dismiss()
            val kept = req.choices.map { it.plugin }.filter { it !in disable }.toSet()
            req.onAnswer(disable, kept)
        }
        dialog
            .setTitle("Replace plugins with Fixes")
            .setDescription(
                "These plugins are now options in Fixes. Choose which ones to disable so their options can " +
                    "replace them.\n\n⚠ Options whose plugin isn't disabled won't work: they stay off while " +
                    "the plugin is enabled. Disabled plugins stay installed; you can turn them back on in Plugins.",
            )
            .setOnOkListener { answer(LinkedHashSet(chosen)) }
            .setOnCancelListener { answer(emptySet()) }
        try {
            val manager = activity.supportFragmentManager
            dialog.show(manager, "FixesReplacePlugins")
            // Its views are made now, so the switches can go in before it's drawn.
            manager.executePendingTransactions()
            val disable = dialog.okButton
            disable.setText("Disable")
            // Discord's own disabled look (faded, not tappable) until a plugin is switched on.
            disable.isEnabled = false
            addSwitches(dialog, req.choices, chosen) { disable.isEnabled = chosen.isNotEmpty() }
            req.dialog = dialog
            req.host = WeakReference(activity)
        } catch (error: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not show the plugin replacement dialog", error)
            try {
                dialog.dismissAllowingStateLoss()
            } catch (_: Throwable) {
            }
        }
    }

    /** A native switch row per plugin, under the dialog's text; in a scrolling box when there are many. */
    private fun addSwitches(dialog: ConfirmDialog, choices: List<Choice>, chosen: MutableSet<String>, onChange: () -> Unit) {
        val body = dialog.body
        val parent = body.parent as ViewGroup
        val context = body.context
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        for (choice in choices) {
            val row = Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, choice.plugin, "Replaced by ${choice.replacedBy}")
            row.isChecked = false
            row.setOnCheckedListener { on ->
                if (on) chosen.add(choice.plugin) else chosen.remove(choice.plugin)
                onChange()
            }
            rows.addView(row)
        }
        val density = context.resources.displayMetrics.density
        val tall = (context.resources.displayMetrics.heightPixels * 0.45f).toInt()
        val scroll = ScrollView(context)
        scroll.addView(rows)
        // Its own height up to about half the screen, then it scrolls.
        val height = if (choices.size > 4) Math.min(tall, (choices.size * 72 * density).toInt()) else ViewGroup.LayoutParams.WRAP_CONTENT
        parent.addView(scroll, parent.indexOfChild(body) + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
    }
}
