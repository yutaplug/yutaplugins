package com.github.yutaplug.fixes.savedmessages

import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.DimenUtils
import com.lytefast.flexinput.R

/** Your reminders, overdue then upcoming, soonest first. Tapping one opens its Remind Me sheet. */
internal class RemindersPage(private val fix: RemindersFix) : SettingsPage() {
    // Aliucord attaches a proxy fragment, so this page's isAdded stays false; whether its view exists is kept here.
    private var alive = false
    private var loading = true

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Reminders")
        alive = true
        fix.register(this)
        loading = !SavedMessages.loaded
        render()
        SavedMessages.refreshInBackground { ok ->
            loading = false
            if (!ok && alive) Utils.showToast("Couldn't load your reminders")
            render()
        }
    }

    override fun onDestroyView() {
        alive = false
        super.onDestroyView()
    }

    internal fun render() {
        if (!alive) return
        if (context == null) return
        linearLayout.removeAllViews()
        val reminders = SavedMessages.reminders()
        if (reminders.isEmpty()) {
            linearLayout.addView(
                note(if (loading) "Loading your reminders…" else "No reminders. Long-press a message and pick Create Reminder to get reminded about it later."),
            )
            return
        }
        val now = System.currentTimeMillis()
        val overdue = reminders.filter { it.dueAt <= now }
        val upcoming = reminders.filter { it.dueAt > now }
        if (overdue.isNotEmpty()) section("Overdue", overdue)
        if (upcoming.isNotEmpty()) section("Upcoming", upcoming)
        linearLayout.addView(note("Tap a reminder to jump to its message, move it or mark it complete."))
    }

    private fun section(title: String, reminders: List<SavedMessage>) {
        linearLayout.addView(TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_Header).apply { text = title })
        reminders.forEach { row(it) }
    }

    /** The message, then when it's due and where. */
    private fun row(reminder: SavedMessage) {
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            val value = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)) setBackgroundResource(value.resourceId)
            setOnClickListener { RemindMeSheet.show(fix, reminder, true, parentFragmentManager) }
        }
        row.addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
                text = SavedUi.describe(reminder)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                background = null
                setPaddingRelative(paddingStart, DimenUtils.dpToPx(10), paddingEnd, 0)
                minHeight = 0
                minimumHeight = 0
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        val place = SavedUi.placeOf(reminder)
        val due = RemindMeSheet.dueText(reminder.dueAt)
        row.addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                text = if (place != null) "$due · $place" else due
                background = null
                setPaddingRelative(paddingStart, DimenUtils.dpToPx(2), paddingEnd, DimenUtils.dpToPx(10))
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        linearLayout.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun note(value: CharSequence) = TextView(requireContext(), null, 0, R.i.UiKit_Settings_Item_SubText).apply {
        text = value
        background = null
        setPaddingRelative(paddingStart, DimenUtils.dpToPx(4), paddingEnd, DimenUtils.dpToPx(8))
    }
}
