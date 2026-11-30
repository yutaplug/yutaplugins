package com.github.yutaplug.fixes

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.discord.views.CheckedSetting
import java.lang.ref.WeakReference

/**
 * Asks which enabled plugins to disable (or uninstall) so the Fixes options replacing them can run: Discord's
 * confirm dialog with a switch per plugin, all off, an "uninstall instead" checkbox, and Cancel / Don't ask again.
 *
 * At startup ([ask]) it waits until a screen has stayed in front for a moment, since Discord relaunches its first
 * screen soon after startup (a dialog on it would be lost), and asks again if its screen closes before it was
 * answered. From the settings ([show]) it opens at once.
 */
internal object ReplacePluginsDialog {
    /** A plugin to ask about, and the option that replaces it. */
    class Choice(val plugin: String, val replacedBy: String)

    enum class Action {
        /** Disable or uninstall [Answer.chosen]; the rest are kept. */
        REPLACE,

        /** Cancel, back or a tap outside: nothing changes, and it's asked again later. */
        LATER,

        /** Don't ask again: every plugin asked about is kept, and the settings warning is hidden. */
        NEVER,
    }

    class Answer(val action: Action, val chosen: Set<String>, val uninstall: Boolean)

    private class Request(val choices: List<Choice>, val onAnswer: (Answer) -> Unit) {
        var dialog: ConfirmDialog? = null
        var host: WeakReference<Activity>? = null
        var candidate: WeakReference<Activity>? = null
        var candidateSince = 0L
        var answered = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var request: Request? = null
    private val tick = Runnable { check() }

    /** Asks about [choices] once a screen is ready (startup). */
    fun ask(choices: List<Choice>, onAnswer: (Answer) -> Unit) {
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
            val dialog = show(front.supportFragmentManager, req.choices) { answer ->
                req.answered = true
                req.onAnswer(answer)
            }
            if (dialog != null) {
                req.dialog = dialog
                req.host = WeakReference(front)
            }
        }
        handler.postDelayed(tick, 500L)
    }

    /** Shows the dialog on [manager] now. Returns it, or null if it couldn't be shown. */
    fun show(manager: FragmentManager, choices: List<Choice>, onAnswer: (Answer) -> Unit): ConfirmDialog? {
        val chosen = LinkedHashSet<String>()
        var uninstall = false
        var answered = false
        val dialog = ConfirmDialog()
        fun answer(action: Action) {
            if (answered) return
            answered = true
            dialog.dismiss()
            onAnswer(Answer(action, if (action == Action.REPLACE) LinkedHashSet(chosen) else emptySet(), uninstall))
        }
        dialog
            .setTitle("Replace plugins with Fixes")
            .setDescription(
                "These plugins are now options in Fixes. Choose which ones to disable or uninstall so their " +
                    "options can replace them.\n\n⚠ Options whose plugin stays enabled won't work: they stay off " +
                    "while the plugin is enabled. Disabled plugins stay installed; you can turn them back on in Plugins.",
            )
            .setOnOkListener { answer(Action.REPLACE) }
            .setOnCancelListener { answer(Action.LATER) }
        return try {
            dialog.show(manager, "FixesReplacePlugins")
            // Its views are made now, so the extra rows can go in before it's drawn.
            manager.executePendingTransactions()
            val ok = dialog.okButton
            fun label() = ok.setText(if (uninstall) "Uninstall" else "Disable")
            label()
            // Discord's own disabled look (faded, not tappable) until a plugin is switched on.
            ok.isEnabled = false
            addRows(dialog, choices, chosen, { ok.isEnabled = chosen.isNotEmpty() }) { checked ->
                uninstall = checked
                label()
            }
            addNeverButton(dialog) { answer(Action.NEVER) }
            dialog
        } catch (error: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not show the plugin replacement dialog", error)
            try {
                dialog.dismissAllowingStateLoss()
            } catch (_: Throwable) {
            }
            null
        }
    }

    /**
     * A native switch row per plugin under the dialog's text (in a scrolling box when there are many), then the
     * "uninstall instead" checkbox.
     */
    private fun addRows(
        dialog: ConfirmDialog,
        choices: List<Choice>,
        chosen: MutableSet<String>,
        onChange: () -> Unit,
        onUninstall: (Boolean) -> Unit,
    ) {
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
        val tall = (context.resources.displayMetrics.heightPixels * 0.4f).toInt()
        val scroll = ScrollView(context)
        scroll.addView(rows)
        // Its own height up to under half the screen, then it scrolls.
        val height = if (choices.size > 4) Math.min(tall, (choices.size * 72 * density).toInt()) else ViewGroup.LayoutParams.WRAP_CONTENT
        var index = parent.indexOfChild(body) + 1
        parent.addView(scroll, index++, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))

        val uninstall = Utils.createCheckedSetting(
            context,
            CheckedSetting.ViewType.CHECK,
            "Uninstall instead of disabling",
            "Deletes the chosen plugins. You can install them again from the plugin repo.",
        )
        uninstall.isChecked = false
        uninstall.setOnCheckedListener { checked -> onUninstall(checked) }
        parent.addView(uninstall, index, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** A "Don't ask again" button before Cancel: the dialog layout's own Cancel button, from another copy of it. */
    private fun addNeverButton(dialog: ConfirmDialog, onClick: () -> Unit) {
        val cancel = dialog.cancelButton
        val buttons = cancel.parent as ViewGroup
        val copy = LayoutInflater.from(cancel.context).inflate(Utils.getResId("leave_guild_dialog", "layout"), buttons, false)
        val never = copy.findViewById<TextView>(Utils.getResId("leave_guild_cancel_btn", "id")) ?: return
        (never.parent as ViewGroup).removeView(never)
        never.id = android.view.View.generateViewId()
        never.text = "Don't ask again"
        never.setOnClickListener { onClick() }
        // Three buttons don't fit at their usual size: this one takes what's left on the left (two lines at most),
        // and the text buttons lose some padding, so Disable/Uninstall keeps its one line.
        val side = (8 * never.resources.displayMetrics.density).toInt()
        for (button in listOf(never, cancel)) {
            button.minWidth = 0
            button.minimumWidth = 0
            button.setPaddingRelative(side, button.paddingTop, side, button.paddingBottom)
        }
        never.maxLines = 2
        never.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        buttons.addView(never, buttons.indexOfChild(cancel), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
}
