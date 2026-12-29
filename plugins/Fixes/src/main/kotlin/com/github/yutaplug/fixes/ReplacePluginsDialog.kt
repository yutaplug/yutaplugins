package com.github.yutaplug.fixes

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.fragment.app.FragmentManager
import com.aliucord.Utils
import com.aliucord.api.PatcherAPI
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.Hook
import com.discord.views.CheckedSetting
import java.lang.ref.WeakReference

/**
 * Asks which enabled plugins to disable (or uninstall) so the Fixes options replacing them can run: Discord's
 * confirm dialog with a switch per plugin, all off, an "uninstall instead" checkbox, and Cancel / Don't ask again.
 *
 * At startup ([ask]) it comes up as soon as a screen in front can show it, and again on the next screen if that one
 * closes before it was answered (Discord relaunches its first screen soon after startup). From the settings ([show])
 * it opens at once.
 *
 * When the screen is rebuilt (rotation, dark mode, window resize), Android brings the dialog back as a bare
 * [ConfirmDialog] ("Confirm", "Are you sure?", buttons that do nothing). [patch] catches that copy and fills it in again
 * with the same choices, so nothing picked so far is lost.
 */
internal object ReplacePluginsDialog {
    /** Whether "Uninstall instead of disabling" starts ticked: the settings' "Uninstall replaced plugins". */
    @Volatile var uninstallByDefault = false

    private const val TAG = "FixesReplacePlugins"

    /** How often it looks for a screen while waiting, and how long a dialog may take to come up before it's shown again. */
    private const val WAIT_TICK = 200L
    private const val SHOW_TIMEOUT = 3000L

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

    /** One question, which outlives the dialog showing it when the screen is rebuilt. */
    private class Session(val choices: List<Choice>, val onAnswer: (Answer) -> Unit) {
        val chosen = LinkedHashSet<String>()
        var uninstall = uninstallByDefault
        var answered = false
        var dialog: ConfirmDialog? = null
        var host: WeakReference<Activity>? = null

        /** Whether the dialog's views were made: until then it hasn't really come up yet. */
        var bound = false

        fun hostAlive(): Boolean {
            val activity = host?.get() ?: return false
            return !activity.isFinishing && !activity.isDestroyed
        }
    }

    /** The startup question, waiting for a screen or open on one. */
    private class Pending(val choices: List<Choice>, val onAnswer: (Answer) -> Unit) {
        var session: Session? = null
        var shownAt = 0L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Pending? = null
    private var current: Session? = null
    private val tick = Runnable { check() }

    /** Fills in the dialog each time its views are made, including the copy Android restores after a rebuild. */
    fun patch(patcher: PatcherAPI) {
        patcher.patch(
            ConfirmDialog::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val dialog = call.thisObject as ConfirmDialog
                if (dialog.tag != TAG) return@Hook
                val session = current
                if (session == null || session.answered) {
                    // Restored after it was answered, or after Discord was restarted: nothing to ask.
                    handler.post { dismissQuietly(dialog) }
                    return@Hook
                }
                session.dialog = dialog
                session.host = dialog.activity?.let { WeakReference<Activity>(it) }
                session.bound = true
                try {
                    fill(dialog, session)
                } catch (error: Throwable) {
                    com.aliucord.Logger("Fixes").error("Could not fill the plugin replacement dialog", error)
                    handler.post { dismissQuietly(dialog) }
                }
            },
        )
    }

    /** Asks about [choices] once a screen is ready (startup). */
    fun ask(choices: List<Choice>, onAnswer: (Answer) -> Unit) {
        handler.post {
            pending = Pending(choices, onAnswer)
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
    }

    fun cancel() {
        handler.removeCallbacks(tick)
        pending = null
        current?.dialog?.let { if (it.isAdded) dismissQuietly(it) }
        current = null
    }

    private fun check() {
        val wait = pending ?: return
        val session = wait.session
        if (session != null) {
            if (session.answered) {
                pending = null
                return
            }
            if (session.hostAlive()) {
                if (session.dialog?.isAdded == true) {
                    handler.postDelayed(tick, 1000L)
                    return
                }
                // Closed without an answer (back or a tap outside): asked again next time Discord starts.
                if (session.bound) {
                    pending = null
                    return
                }
                // Still coming up.
                if (SystemClock.uptimeMillis() - wait.shownAt < SHOW_TIMEOUT) {
                    handler.postDelayed(tick, WAIT_TICK)
                    return
                }
                // It never came up (Android refused it while the screen was going away): shown again below.
            }
            // Its screen closed. If the screen is only being rebuilt, the restored copy picks the session up again
            // (and the check above sees it next time); otherwise it's shown again on the next screen.
        }
        // Shown at once on the screen in front. Discord relaunches its first screen soon after startup, and then it's
        // simply shown again on the new one.
        val front = OpenActivities.front() as? FragmentActivity
        if (front != null && ready(front)) {
            wait.session = open(front.supportFragmentManager, wait.choices, wait.onAnswer)?.also {
                it.host = WeakReference(front)
            }
            wait.shownAt = SystemClock.uptimeMillis()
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

    /** Shows the dialog on [manager] now. Returns it, or null if it couldn't be shown. */
    fun show(manager: FragmentManager, choices: List<Choice>, onAnswer: (Answer) -> Unit): ConfirmDialog? =
        open(manager, choices, onAnswer)?.dialog

    private fun open(manager: FragmentManager, choices: List<Choice>, onAnswer: (Answer) -> Unit): Session? {
        val session = Session(choices, onAnswer)
        val dialog = ConfirmDialog()
        session.dialog = dialog
        current = session
        return try {
            // [patch] fills it in once its views are made.
            dialog.show(manager, TAG)
            session
        } catch (error: Throwable) {
            com.aliucord.Logger("Fixes").error("Could not show the plugin replacement dialog", error)
            if (current === session) current = null
            dismissQuietly(dialog)
            null
        }
    }

    private fun dismissQuietly(dialog: ConfirmDialog) {
        try {
            dialog.dismissAllowingStateLoss()
        } catch (_: Throwable) {
        }
    }

    private fun finish(session: Session, action: Action) {
        if (session.answered) return
        session.answered = true
        if (current === session) current = null
        session.dialog?.let { dismissQuietly(it) }
        val chosen = if (action == Action.REPLACE) LinkedHashSet(session.chosen) else emptySet<String>()
        session.onAnswer(Answer(action, chosen, session.uninstall))
    }

    /** Puts the title, text, rows and buttons into a freshly made dialog, from what [session] has picked so far. */
    private fun fill(dialog: ConfirmDialog, session: Session) {
        dialog.header.text = "Replace plugins with Fixes"
        val body = dialog.body
        body.text = "These plugins are now options in Fixes. Choose which ones to disable or uninstall so their " +
            "options can replace them.\n\n⚠ Options whose plugin stays enabled won't work: they stay off " +
            "while the plugin is enabled. Disabled plugins stay installed; you can turn them back on in Plugins."

        val ok = dialog.okButton
        fun refreshOk() {
            ok.setText(if (session.uninstall) "Uninstall" else "Disable")
            // Discord's own disabled look (faded, not tappable) until a plugin is switched on.
            ok.isEnabled = session.chosen.isNotEmpty()
        }
        refreshOk()
        ok.setOnClickListener { finish(session, Action.REPLACE) }
        dialog.cancelButton.setOnClickListener { finish(session, Action.LATER) }

        addScrollingContent(body, session) { refreshOk() }
        addNeverButton(dialog) { finish(session, Action.NEVER) }
    }

    /**
     * Moves the text into a scrolling box together with a native switch row per plugin and the "uninstall instead"
     * checkbox. The box takes whatever height the screen leaves after the title and buttons, so in landscape (or
     * with many plugins) everything scrolls and the buttons stay in view.
     */
    private fun addScrollingContent(body: TextView, session: Session, onChange: () -> Unit) {
        val root = body.parent as ViewGroup
        val context = body.context
        val at = root.indexOfChild(body)
        root.removeView(body)

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.addView(body)
        for (choice in session.choices) {
            val row = Utils.createCheckedSetting(
                context,
                CheckedSetting.ViewType.SWITCH,
                choice.plugin,
                "Replaced by ${choice.replacedBy}",
            )
            row.isChecked = choice.plugin in session.chosen
            row.setOnCheckedListener { on ->
                if (on) session.chosen.add(choice.plugin) else session.chosen.remove(choice.plugin)
                onChange()
            }
            content.addView(row)
        }
        val uninstall = Utils.createCheckedSetting(
            context,
            CheckedSetting.ViewType.CHECK,
            "Uninstall instead of disabling",
            "Deletes the chosen plugins. You can install them again from the plugin repo.",
        )
        uninstall.isChecked = session.uninstall
        uninstall.setOnCheckedListener { checked ->
            session.uninstall = checked
            onChange()
        }
        content.addView(uninstall)
        addScroller(root, at, content)
    }

    /**
     * Makes a [ConfirmDialog]'s text scroll, so a long list in it doesn't push the buttons off the screen. Call it
     * once the dialog's view exists (after `executePendingTransactions`).
     */
    fun makeBodyScroll(dialog: ConfirmDialog) {
        val body = dialog.body
        val root = body.parent as? LinearLayout ?: return
        val at = root.indexOfChild(body)
        root.removeView(body)
        addScroller(root, at, body)
    }

    private fun addScroller(root: ViewGroup, at: Int, content: View) {
        val scroll = ScrollView(root.context)
        scroll.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Wrap content, but with a weight: when the dialog would be taller than the screen, this is the part that
        // shrinks (and scrolls) instead of the buttons being cut off.
        root.addView(scroll, at, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    /**
     * A "Don't ask again" button before Cancel: the dialog layout's own Cancel button, from another copy of it. Also
     * used by [BackportsDialog] and the settings' cards.
     */
    fun addNeverButton(dialog: ConfirmDialog, label: String = "Don't ask again", onClick: () -> Unit) {
        val cancel = dialog.cancelButton
        val buttons = cancel.parent as ViewGroup
        val copy = LayoutInflater.from(cancel.context).inflate(Utils.getResId("leave_guild_dialog", "layout"), buttons, false)
        val never = copy.findViewById<TextView>(Utils.getResId("leave_guild_cancel_btn", "id")) ?: return
        (never.parent as ViewGroup).removeView(never)
        never.id = View.generateViewId()
        never.text = label
        never.setOnClickListener { onClick() }
        // Three buttons don't fit at their usual size: this one takes what's left on the left (two lines at most),
        // and the text buttons lose some padding, so the main button keeps its one line.
        val side = (8 * never.resources.displayMetrics.density).toInt()
        for (button in listOf(never, cancel)) {
            button.minWidth = 0
            button.minimumWidth = 0
            button.setPaddingRelative(side, button.paddingTop, side, button.paddingBottom)
        }
        never.maxLines = 2
        never.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        buttons.addView(never, buttons.indexOfChild(cancel), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
}
