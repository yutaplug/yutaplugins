package com.github.yutaplug.fixes.modernprofile

import android.content.res.Resources
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.discord.stores.StoreUserNotes
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow
import com.google.android.material.textfield.TextInputLayout

/**
 * The note on a profile as one row, which opens [EditNotePage]. It's in the card of Discord's own note box, which is
 * hidden but stays: Discord saves what's in that box each time the profile closes, so it's kept equal to the note.
 */
internal class NoteCard(private val resources: Resources?) {
    private val titleId by lazy { ThemeUi.resourceId("user_sheet_note_header", "id") }
    private val boxId by lazy { ThemeUi.resourceId("user_sheet_note_text_field_wrap", "id") }

    /** The card with the row in it, or null when the note is hidden (Hide notes). */
    fun show(root: View, state: WidgetUserSheetViewModel.ViewState.Loaded): ViewGroup? {
        val box = root.findViewById<TextInputLayout>(boxId) ?: return null
        val card = box.parent as? ViewGroup ?: return null
        val note = noteIn(state.userNoteFetchState)
        val row = card.findViewWithTag<TextView>(TAG) ?: run {
            if (box.visibility != View.VISIBLE) return null
            addRow(card)
        }
        root.findViewById<View>(titleId)?.visibility = View.GONE
        box.visibility = View.GONE
        // Discord leaves the old text in the box when a note was removed, and would save it again.
        val field = box.editText
        if (note != null && field != null && field.text.toString() != note) field.setText(note)
        row.text = words(row, note ?: "")
        val userId = state.user.id
        row.setOnClickListener { if (note != null) Utils.openPageWithProxy(it.context, EditNotePage(userId, note)) }
        row.isEnabled = note != null
        return card
    }

    fun undo(card: ViewGroup) {
        val row = card.findViewWithTag<View>(TAG) ?: return
        card.removeView(row)
        setTopMargin(card, 0)
        card.findViewById<View>(boxId)?.visibility = View.VISIBLE
        (card.parent as? View)?.findViewById<View>(titleId)?.visibility = View.VISIBLE
    }

    private fun addRow(card: ViewGroup): TextView {
        val context = card.context
        val row = LayoutInflater.from(context)
            .inflate(ThemeUi.resourceId("icon_list_item_text_view", "layout"), card, false) as TextView
        row.tag = TAG
        val icon = PickRow.ownIcon(resources, "new_icon_paperplus", ThemeUi.color(context, "colorInteractiveActive", Color.WHITE))
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, icon, null)
        card.addView(row)
        // The title above it had the room between the cards.
        setTopMargin(card, ThemeUi.dp(context, 8))
        return row
    }

    private fun setTopMargin(card: View, margin: Int) {
        val params = card.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        params.topMargin = margin
        card.layoutParams = params
    }

    private fun words(row: TextView, note: String): CharSequence {
        if (note.trim().isEmpty()) return TITLE
        val text = SpannableStringBuilder(TITLE).append('\n')
        val from = text.length
        text.append(note.trim())
        text.setSpan(RelativeSizeSpan(0.85f), from, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val faint = ThemeUi.color(row.context, "colorHeaderSecondary", Color.GRAY)
        text.setSpan(ForegroundColorSpan(faint), from, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return text
    }

    companion object {
        const val TITLE = "Note (only visible to you)"
        private const val TAG = "fixes_modern_note"

        /**
         * The note, empty when there's none, or null while it isn't known yet. Never from the view state's `userNote`:
         * that has the note only once, right after it loaded, and null each time the profile is drawn again.
         */
        fun noteIn(state: StoreUserNotes.UserNoteState?): String? = when (state) {
            is StoreUserNotes.UserNoteState.Loaded -> state.note.note ?: ""
            is StoreUserNotes.UserNoteState.Empty -> ""
            else -> null
        }
    }
}
