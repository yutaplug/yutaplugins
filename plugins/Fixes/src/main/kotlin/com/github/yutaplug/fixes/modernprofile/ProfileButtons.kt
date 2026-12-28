package com.github.yutaplug.fixes.modernprofile

import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ReplacementSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import com.aliucord.Utils
import com.discord.utilities.font.FontUtils
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.modernlayout.ModernShapes
import com.github.yutaplug.fixes.onboarding.PickRow

/**
 * Newer Discord's look for the buttons under the name on profiles: rounded ones with their icon before the text. They
 * stay Discord's own buttons, so what they do and when they show is Discord's, and other fixes can still hide them.
 */
internal class ProfileButtons(private val resources: Resources?) {
    /** [icon] is Fixes' own, null for Discord's. One that [asksFriend] comes first, and leaves the others their icons. */
    private class Kind(id: String, val icon: String?, val asksFriend: Boolean = false) {
        val id by lazy { Utils.getResId(id, "id") }
    }

    private val kinds = listOf(
        Kind("user_sheet_add_friend_action_button", "new_icon_userplus", asksFriend = true),
        Kind("user_sheet_pending_friend_request_action_button", null, asksFriend = true),
        Kind("user_sheet_message_action_button", "new_icon_chat"),
        Kind("user_sheet_call_action_button", "new_icon_phonecall"),
    )
    private val callId by lazy { Utils.getResId("user_sheet_call_action_button", "id") }
    private val videoId by lazy { Utils.getResId("user_sheet_video_action_button", "id") }

    /** How a button was, to undo it. Kept as its tag. */
    private class Before(button: Button) {
        val text: CharSequence = button.text
        private val icons = button.compoundDrawables
        private val background: Drawable? = button.background
        private val params = button.layoutParams
        private val padding = intArrayOf(button.paddingLeft, button.paddingTop, button.paddingRight, button.paddingBottom)
        private val size = button.textSize
        private val font: Typeface? = button.typeface
        private val color: ColorStateList = button.textColors
        private val gravity = button.gravity
        private val least = intArrayOf(button.minWidth, button.minimumWidth, button.minHeight, button.minimumHeight)

        /** Whether only its icon shows now. */
        var onlyIcon: Boolean? = null

        fun restore(button: Button) {
            button.text = text
            button.contentDescription = null
            button.setCompoundDrawables(icons[0], icons[1], icons[2], icons[3])
            button.background = background
            button.layoutParams = params
            button.setPadding(padding[0], padding[1], padding[2], padding[3])
            button.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            button.typeface = font
            button.setTextColor(color)
            button.gravity = gravity
            button.isSingleLine = false
            button.ellipsize = null
            button.minWidth = least[0]
            button.minimumWidth = least[1]
            button.minHeight = least[2]
            button.minimumHeight = least[3]
            button.tag = null
        }
    }

    /**
     * Called each time Discord set the row up. The buttons are only made over once. Like in newer Discord there's one
     * button for both kinds of calls: [onCall] asks which.
     */
    fun apply(row: LinearLayout, onCall: () -> Unit) {
        val context = row.context
        row.findViewById<View>(videoId)?.visibility = View.GONE
        row.findViewById<View>(callId)?.setOnClickListener { onCall() }
        val side = ThemeUi.dp(context, 10)
        // The row's own padding, which Discord never changes: also how it's known that this row was done.
        if (row.paddingLeft != side) {
            row.setPadding(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8))
            moveFriendButtons(row, 0)
        }
        val asksFriend = kinds.any { it.asksFriend && row.findViewById<View>(it.id)?.visibility == View.VISIBLE }
        for (kind in kinds) {
            val button = row.findViewById<Button>(kind.id) ?: continue
            val before = button.tag as? Before ?: Before(button).also {
                makeOver(button)
                button.tag = it
            }
            val onlyIcon = asksFriend && !kind.asksFriend
            if (before.onlyIcon == onlyIcon) continue
            before.onlyIcon = onlyIcon
            fill(button, kind, before.text, onlyIcon)
        }
    }

    fun undo(row: LinearLayout) {
        if (row.paddingLeft == 0) return
        row.setPadding(0, 0, 0, 0)
        moveFriendButtons(row, -1)
        // Hidden together by other fixes, if at all.
        row.findViewById<View>(callId)?.let { row.findViewById<View>(videoId)?.visibility = it.visibility }
        for (kind in kinds) {
            val button = row.findViewById<Button>(kind.id) ?: continue
            (button.tag as? Before)?.restore(button)
        }
    }

    /** To the start of the row ([to] 0), or back to its end (-1). Only one of them is ever shown. */
    private fun moveFriendButtons(row: LinearLayout, to: Int) {
        for (kind in kinds) {
            if (!kind.asksFriend) continue
            val button = row.findViewById<View>(kind.id) ?: continue
            row.removeView(button)
            row.addView(button, to)
        }
    }

    private fun makeOver(button: Button) {
        val context = button.context
        val round = ThemeUi.dp(context, 8).toFloat()
        fun shape(color: Int) = GradientDrawable().apply {
            cornerRadius = round
            setColor(color)
        }
        button.background = ModernShapes.pressable(context, shape(ModernColors.button(context)), shape(-1))
        val inset = ThemeUi.dp(context, 4)
        button.setPadding(inset, inset, inset, inset)
        button.setCompoundDrawables(null, null, null, null)
        button.gravity = Gravity.CENTER
        button.isSingleLine = true
        button.ellipsize = TextUtils.TruncateAt.END
        button.textSize = 14f
        button.typeface = FontUtils.INSTANCE.getThemedFont(context, ThemeUi.resourceId("font_primary_semibold", "attr"))
        button.minWidth = 0
        button.minimumWidth = 0
        button.minHeight = ThemeUi.dp(context, 40)
        button.minimumHeight = ThemeUi.dp(context, 40)
    }

    private fun fill(button: Button, kind: Kind, name: CharSequence, onlyIcon: Boolean) {
        val context = button.context
        val color = ModernColors.strong(context)
        button.setTextColor(color)
        val icon = if (kind.icon != null) {
            PickRow.ownIcon(resources, kind.icon, color)
        } else {
            PickRow.discordIcon(context, "ic_user_profile_action_pending", color)
        }
        val size = ThemeUi.dp(context, if (onlyIcon) 20 else 16)
        icon?.setBounds(0, 0, size, size)
        val text = SpannableStringBuilder()
        if (icon != null) {
            text.append(' ')
            text.setSpan(IconSpan(icon, if (onlyIcon) 0 else ThemeUi.dp(context, 6)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (!onlyIcon || icon == null) text.append(name)
        button.text = text
        button.contentDescription = name

        val gap = ThemeUi.dp(context, 6)
        val params = if (onlyIcon) {
            LinearLayout.LayoutParams(ThemeUi.dp(context, 40), ViewGroup.LayoutParams.WRAP_CONTENT)
        } else {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        params.setMargins(gap, 0, gap, 0)
        button.layoutParams = params
    }

    /** An icon in the middle of the text's line, with [gap] after it. */
    private class IconSpan(private val icon: Drawable, private val gap: Int) : ReplacementSpan() {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, metrics: Paint.FontMetricsInt?): Int {
            // The line stays as high as with text, also when there's only the icon.
            if (metrics != null) paint.getFontMetricsInt(metrics)
            return icon.bounds.width() + gap
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence?,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint,
        ) {
            canvas.save()
            canvas.translate(x, (top + bottom - icon.bounds.height()) / 2f)
            icon.draw(canvas)
            canvas.restore()
        }
    }
}
