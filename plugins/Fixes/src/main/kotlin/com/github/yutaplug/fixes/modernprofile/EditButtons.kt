package com.github.yutaplug.fixes.modernprofile

import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow
import com.google.android.flexbox.FlexboxLayout
import com.google.android.material.button.MaterialButton

/**
 * Newer Discord's look for the two edit buttons on your own profile: blurple, with a pencil, and one above the other.
 * They stay Discord's own buttons, which only shows the second one in a server.
 */
internal class EditButtons(private val resources: Resources?) {
    /** Each button's id, with Discord's old name for it and the newer one. */
    private class Kind(id: String, val oldName: String, val newName: String) {
        val id by lazy { ThemeUi.resourceId(id, "id") }
    }

    private val kinds = listOf(
        Kind("user_sheet_profile_edit_button", "Edit Default Profile", "Edit Main Profile"),
        Kind("user_sheet_profile_identity_button", "Edit Server Profile", "Edit Per-server Profile"),
    )

    /** How a button was, to undo it. Kept as its tag. */
    private class Before(button: MaterialButton) {
        private val text = button.text
        private val params = button.layoutParams
        private val fill: ColorStateList? = button.backgroundTintList
        private val textColor = button.textColors
        private val corners = button.cornerRadius
        private val icon: Drawable? = button.icon
        private val iconTint: ColorStateList? = button.iconTint
        private val iconGravity = button.iconGravity
        private val iconPadding = button.iconPadding
        private val iconSize = button.iconSize
        private val height = button.minHeight

        fun restore(button: MaterialButton) {
            button.text = text
            button.layoutParams = params
            button.backgroundTintList = fill
            button.setTextColor(textColor)
            button.cornerRadius = corners
            button.icon = icon
            button.iconTint = iconTint
            button.iconGravity = iconGravity
            button.iconPadding = iconPadding
            button.iconSize = iconSize
            button.minHeight = height
            button.tag = null
        }
    }

    /** Called each time Discord set the profile up. The buttons are only made over once. */
    fun apply(row: FlexboxLayout) {
        if (row.visibility != View.VISIBLE || row.flexDirection == COLUMN) return
        row.flexDirection = COLUMN
        for ((place, kind) in kinds.withIndex()) {
            val button = row.findViewById<MaterialButton>(kind.id) ?: continue
            button.tag = Before(button)
            makeOver(button, kind, place > 0)
        }
    }

    fun undo(row: FlexboxLayout) {
        if (row.flexDirection != COLUMN) return
        row.flexDirection = ROW
        for (kind in kinds) {
            val button = row.findViewById<MaterialButton>(kind.id) ?: continue
            (button.tag as? Before)?.restore(button)
        }
    }

    private fun makeOver(button: MaterialButton, kind: Kind, below: Boolean) {
        val context = button.context
        // In other languages Discord's own translation stays.
        if (button.text.toString() == kind.oldName) button.text = kind.newName
        val white = ColorStateList.valueOf(Color.WHITE)
        button.backgroundTintList = ColorStateList.valueOf(BLURPLE)
        button.setTextColor(white)
        button.cornerRadius = ThemeUi.dp(context, 8)
        button.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        button.iconPadding = ThemeUi.dp(context, 6)
        button.iconSize = ThemeUi.dp(context, 18)
        button.iconTint = white
        button.icon = PickRow.ownIcon(resources, "new_icon_pencil", null)
        button.minHeight = ThemeUi.dp(context, 44)
        // Without the half of the row's width each had.
        button.layoutParams = FlexboxLayout.LayoutParams(
            ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                // The buttons have some empty room above and below them already.
                .apply { if (below) topMargin = ThemeUi.dp(context, 2) },
        )
    }

    private companion object {
        /** Flexbox's own values. */
        const val ROW = 0
        const val COLUMN = 2

        /** Discord's, the same in every theme. */
        const val BLURPLE = 0xFF5865F2.toInt()
    }
}
