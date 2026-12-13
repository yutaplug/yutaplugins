package com.github.yutaplug.fixes

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.Hook
import com.discord.views.CheckedSetting
import java.lang.ref.WeakReference

/**
 * Asks which backports to turn on, once, when Fixes is installed or updated to the version where backports became
 * optional, and again with only the new ones when an update adds backports: Discord's confirm dialog with a "Select all" switch (off selects none), a native switch per backport, and
 * an "uninstall instead" checkbox when a backport replaces a plugin that's enabled, then Don't ask again / Later / Save.
 *
 * Like [ReplacePluginsDialog], it comes up as soon as a screen can show it, comes up again on the next screen if Discord
 * closes that one first (it relaunches its first screen soon after startup), and fills in the bare copy Android restores
 * when the screen is rebuilt.
 */
internal object BackportsDialog {
    private const val TAG = "FixesBackports"

    /** How often it looks for a screen while waiting, and how long a dialog may take to come up before it's shown again. */
    private const val WAIT_TICK = 200L
    private const val SHOW_TIMEOUT = 3000L

    /** A backport to offer, and the enabled plugins turning it on disables or uninstalls. */
    class Choice(val fix: Fix, val plugins: List<String>)

    /**
     * The backports picked, and whether their plugins are uninstalled instead of disabled. Null: asked again later.
     * [never]: "Don't ask again", nothing changes and the question isn't asked again (not even about new backports).
     */
    class Answer(val chosen: Set<Fix>, val uninstall: Boolean, val never: Boolean = false)

    private class Question(
        val choices: List<Choice>,
        picked: Set<Fix>,
        uninstall: Boolean,
        val onlyNew: Boolean,
        val onAnswer: (Answer?) -> Unit,
    ) {
        val chosen = LinkedHashSet(picked)
        var uninstall = uninstall
        var answered = false
        var shownOn: WeakReference<Activity>? = null
        var dialog: ConfirmDialog? = null

        /** Whether the dialog's views were made: until then it hasn't really come up yet. */
        var bound = false
        var shownAt = 0L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var question: Question? = null
    private val tick = Runnable { check() }

    fun patch(patcher: PatcherAPI) {
        patcher.patch(
            ConfirmDialog::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val dialog = call.thisObject as ConfirmDialog
                if (dialog.tag != TAG) return@Hook
                val asked = question
                if (asked == null || asked.answered) {
                    handler.post { dismiss(dialog) }
                    return@Hook
                }
                asked.dialog = dialog
                asked.shownOn = dialog.activity?.let { WeakReference<Activity>(it) }
                asked.bound = true
                try {
                    fill(dialog, asked)
                } catch (error: Throwable) {
                    com.aliucord.Logger("Fixes").error("Could not fill the backports dialog", error)
                    handler.post { dismiss(dialog) }
                }
            },
        )
    }

    /** Asks once a screen is ready. [picked] start switched on. [onlyNew]: only backports added by an update. */
    fun ask(choices: List<Choice>, picked: Set<Fix>, uninstall: Boolean, onlyNew: Boolean, onAnswer: (Answer?) -> Unit) {
        handler.post {
            question = Question(choices, picked, uninstall, onlyNew, onAnswer)
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
    }

    fun cancel() {
        handler.removeCallbacks(tick)
        question?.dialog?.let { if (it.isAdded) dismiss(it) }
        question = null
    }

    private fun check() {
        val asked = question ?: return
        if (asked.answered) return
        val host = asked.shownOn?.get()
        if (asked.dialog != null && host != null && !host.isFinishing && !host.isDestroyed) {
            if (asked.dialog?.isAdded == true) {
                handler.postDelayed(tick, 1000L)
                return
            }
            // Closed with back or a tap outside: same as Later.
            if (asked.bound) {
                answer(asked, null)
                return
            }
            // Still coming up.
            if (SystemClock.uptimeMillis() - asked.shownAt < SHOW_TIMEOUT) {
                handler.postDelayed(tick, WAIT_TICK)
                return
            }
            // It never came up (Android refused it while the screen was going away): asked again below.
        }
        // Not shown yet, or its screen closed: shown at once on the screen in front. Discord relaunches its first screen
        // soon after startup, and then it's simply shown again on the new one (a screen that's only rebuilt brings its
        // own copy back, which [patch] fills in).
        val front = OpenActivities.front() as? FragmentActivity
        if (front != null && ready(front)) {
            show(front, asked)
        }
        handler.postDelayed(tick, WAIT_TICK)
    }

    /**
     * Whether [screen] can show the dialog now: in front and resumed (a screen still being rebuilt hasn't brought back
     * its own copy yet), and without one already.
     */
    private fun ready(screen: FragmentActivity): Boolean {
        if (screen.isFinishing || screen.isDestroyed) return false
        if (screen.lifecycle.currentState != Lifecycle.State.RESUMED) return false
        val manager = screen.supportFragmentManager
        return !manager.isStateSaved && manager.findFragmentByTag(TAG) == null
    }

    private fun show(screen: FragmentActivity, asked: Question) {
        val dialog = ConfirmDialog()
        asked.dialog = dialog
        asked.shownOn = WeakReference(screen)
        asked.bound = false
        asked.shownAt = SystemClock.uptimeMillis()
        try {
            // [patch] fills it in once its views are made.
            dialog.show(screen.supportFragmentManager, TAG)
        } catch (error: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not show the backports dialog", error)
            asked.dialog = null
            asked.shownOn = null
        }
    }

    private fun dismiss(dialog: ConfirmDialog) {
        try {
            dialog.dismissAllowingStateLoss()
        } catch (_: Throwable) {
        }
    }

    private fun answer(asked: Question, result: Answer?) {
        if (asked.answered) return
        asked.answered = true
        handler.removeCallbacks(tick)
        if (question === asked) question = null
        asked.dialog?.let { dismiss(it) }
        asked.onAnswer(result)
    }

    private fun fill(dialog: ConfirmDialog, asked: Question) {
        val body = dialog.body
        val pluginNote = "⚠ Some backports replace a plugin you have. Your plugins stay as they are unless you turn " +
            "on the backport that replaces one: that disables the plugin (or uninstalls it, if you tick the box at " +
            "the end), since the two can't run together."
        if (asked.onlyNew) {
            dialog.header.text = if (asked.choices.size == 1) "New backport" else "New backports"
            body.text = "This update brings " + (if (asked.choices.size == 1) "a new backport" else "new backports") +
                ". Turn on the ones you want; your other backports stay as they are. You can change them any time " +
                "in Fixes' settings, under Backports." +
                (if (asked.choices.any { it.plugins.isNotEmpty() }) "\n\n$pluginNote" else "")
        } else {
            dialog.header.text = "Choose your backports"
            body.text = "Backports bring features from newer Discord to this version. They're now optional: only the " +
                "ones you pick here are turned on. You can change them any time in Fixes' settings, under " +
                "Backports.\n\n$pluginNote Save once and you'll only be asked again about new backports."
        }

        dialog.okButton.setText("Save")
        dialog.okButton.setOnClickListener { answer(asked, Answer(LinkedHashSet(asked.chosen), asked.uninstall)) }
        dialog.cancelButton.setText("Later")
        dialog.cancelButton.setOnClickListener { answer(asked, null) }
        ReplacePluginsDialog.addNeverButton(dialog) { answer(asked, Answer(emptySet(), false, never = true)) }

        val root = body.parent as ViewGroup
        val context = body.context
        val at = root.indexOfChild(body)
        root.removeView(body)
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.addView(body)

        val all = Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, "Select all", "Turn off to select none.")
        // Pointless for a single backport (one new one after an update).
        if (asked.choices.size > 1) content.addView(all)
        val rows = ArrayList<Pair<Choice, CheckedSetting>>()
        // Set while switches are flipped here, in case that runs their listeners.
        var syncing = false
        fun allPicked() = asked.choices.all { it.fix in asked.chosen }
        all.isChecked = allPicked()
        for (choice in asked.choices) {
            val note = if (choice.plugins.isEmpty()) "" else "\nReplaces ${choice.plugins.joinToString(", ")}: turning this on disables it."
            // A warning (like New themes not working with theme plugins) is said here too, before it's turned on.
            val warning = choice.fix.warning?.let { "\u26a0 $it\n\n" } ?: ""
            val row = Utils.createCheckedSetting(context, CheckedSetting.ViewType.SWITCH, choice.fix.title, warning + choice.fix.description + note)
            row.isChecked = choice.fix in asked.chosen
            row.setOnCheckedListener { on ->
                if (syncing) return@setOnCheckedListener
                if (on) asked.chosen.add(choice.fix) else asked.chosen.remove(choice.fix)
                syncing = true
                all.isChecked = allPicked()
                syncing = false
            }
            rows.add(choice to row)
            content.addView(row)
        }
        all.setOnCheckedListener { on ->
            if (syncing) return@setOnCheckedListener
            asked.chosen.clear()
            if (on) asked.choices.forEach { asked.chosen.add(it.fix) }
            syncing = true
            for ((_, row) in rows) row.isChecked = on
            syncing = false
        }

        if (asked.choices.any { it.plugins.isNotEmpty() }) {
            val uninstall = Utils.createCheckedSetting(
                context,
                CheckedSetting.ViewType.CHECK,
                "Uninstall instead of disabling",
                "Deletes the plugins replaced by the backports you picked. You can install them again from the plugin repo.",
            )
            uninstall.isChecked = asked.uninstall
            uninstall.setOnCheckedListener { checked -> asked.uninstall = checked }
            content.addView(uninstall)
        }

        val scroll = ScrollView(context)
        scroll.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Takes what the screen leaves after the title and buttons, so the buttons stay in view.
        root.addView(scroll, at, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
}
