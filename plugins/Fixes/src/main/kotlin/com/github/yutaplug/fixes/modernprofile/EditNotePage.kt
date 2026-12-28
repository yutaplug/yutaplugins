package com.github.yutaplug.fixes.modernprofile

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.discord.utilities.font.FontUtils
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors

/** Newer Discord's Edit Note screen: your note about someone in one big box, saved with the button at the top. */
internal class EditNotePage(private val userId: Long, private val before: String) : SettingsPage() {
    private var saving = false

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        val context = linearLayout.context
        setActionBarTitle(context.getString(ThemeUi.resourceId("edit_note", "string")))
        setActionBarSubtitle(null)

        val strong = ThemeUi.color(context, "colorHeaderPrimary", Color.WHITE)
        val faint = ThemeUi.color(context, "colorHeaderSecondary", Color.GRAY)
        val semibold = font(context, "font_primary_semibold")
        val normal = font(context, "font_primary_normal")

        linearLayout.addView(
            TextView(context).apply {
                text = NoteCard.TITLE
                textSize = 14f
                typeface = semibold
                setTextColor(faint)
            },
        )

        val pad = ThemeUi.dp(context, 12)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(ModernColors.card(context))
                setStroke(ThemeUi.dp(context, 1), ModernColors.accent(context))
                cornerRadius = pad.toFloat()
            }
        }
        val field = EditText(context).apply {
            background = null
            setPadding(0, 0, 0, 0)
            gravity = Gravity.TOP or Gravity.START
            minLines = 5
            textSize = 16f
            typeface = normal
            setTextColor(strong)
            setHintTextColor(ThemeUi.color(context, "colorTextMuted", Color.GRAY))
            hint = context.getString(ThemeUi.resourceId("note_placeholder_mobile", "string"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(MAX_LENGTH))
            setText(before)
            setSelection(text.length)
        }
        val left = TextView(context).apply {
            textSize = 12f
            typeface = semibold
            gravity = Gravity.END
            setTextColor(faint)
        }
        box.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(left, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        linearLayout.addView(
            box,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ThemeUi.dp(context, 8) },
        )

        // A view of its own: a menu's text is always in capitals, in the toolbar's color.
        val save = TextView(context).apply {
            text = context.getString(ThemeUi.resourceId("save", "string"))
            textSize = 16f
            typeface = semibold
            setTextColor(ModernColors.accent(context))
            val side = ThemeUi.dp(context, 16)
            setPadding(side, pad, side, pad)
            setOnClickListener { save(field) }
        }
        headerBar.menu.add(save.text).setActionView(save).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)

        fun update() {
            val now = field.text.toString()
            left.text = (MAX_LENGTH - now.length).toString()
            save.isEnabled = now != before
            save.alpha = if (save.isEnabled) 1f else 0.5f
        }
        update()
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) = update()
        })
        box.setOnClickListener { openKeyboard(field) }
        // Once the screen is in front: before that, Android ignores it.
        field.postDelayed({ if (field.isAttachedToWindow) openKeyboard(field) }, 250)
    }

    private fun save(field: EditText) {
        if (saving) return
        saving = true
        // The app's context, as Discord shows an error with it after this screen is gone.
        StoreStream.getUsersNotes().saveNote(Utils.appContext, userId, field.text.toString().trim())
        keyboard(field).hideSoftInputFromWindow(field.windowToken, 0)
        var context: Context? = field.context
        while (context !is Activity && context is ContextWrapper) context = context.baseContext
        (context as? Activity)?.finish()
    }

    private fun openKeyboard(field: EditText) {
        field.requestFocus()
        keyboard(field).showSoftInput(field, 0)
    }

    private fun keyboard(field: View) = field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private fun font(context: Context, name: String): Typeface? =
        FontUtils.INSTANCE.getThemedFont(context, ThemeUi.resourceId(name, "attr"))

    private companion object {
        /** Discord's own limit. */
        const val MAX_LENGTH = 256
    }
}
