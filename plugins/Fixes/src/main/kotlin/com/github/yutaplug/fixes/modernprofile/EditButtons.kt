package com.github.yutaplug.fixes.modernprofile

import android.animation.StateListAnimator
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.profilestyles.SheetLooks
import com.google.android.flexbox.FlexboxLayout
import com.google.android.material.button.MaterialButton

/**
 * Newer Discord's look for the two edit buttons on your own profile: with a pencil, and one above the other. They're
 * blurple (or a custom theme's color for it), and like the profile's cards when it has colors of its own (Profile
 * effects). They stay Discord's own buttons, which only shows the second one in a server.
 */
internal class EditButtons(private val resources: Resources?) {
    /** Each button's id, with Discord's old name for it and the newer one. */
    private class Kind(id: String, val oldName: String, val newName: String) {
        val id by lazy { ThemeUi.resourceId(id, "id") }
    }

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
        private val elevation = button.elevation
        private val pressing: StateListAnimator? = button.stateListAnimator

        fun restoreShadow(button: MaterialButton) {
            button.elevation = elevation
            button.stateListAnimator = pressing
        }

        fun restore(button: MaterialButton) {
            restoreShadow(button)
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
        SheetLooks.cardColorAround(row)?.let { blendIn(row, it) }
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
        fill(button)
        button.cornerRadius = ThemeUi.dp(context, 8)
        button.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        button.iconPadding = ThemeUi.dp(context, 6)
        button.iconSize = ThemeUi.dp(context, 18)
        button.icon = PickRow.ownIcon(resources, "new_icon_pencil", null)
        button.minHeight = ThemeUi.dp(context, 44)
        // Without the half of the row's width each had.
        button.layoutParams = FlexboxLayout.LayoutParams(
            ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                // The buttons have some empty room above and below them already.
                .apply { if (below) topMargin = ThemeUi.dp(context, 2) },
        )
    }

    companion object {
        private val kinds = listOf(
            Kind("user_sheet_profile_edit_button", "Edit Default Profile", "Edit Main Profile"),
            Kind("user_sheet_profile_identity_button", "Edit Server Profile", "Edit Per-server Profile"),
        )

        /** Flexbox's own values. */
        private const val ROW = 0
        private const val COLUMN = 2

        private const val BLURPLE = 0xFF5865F2.toInt()

        /** The buttons' own colors, on a profile without colors of its own. */
        private fun fill(button: MaterialButton) {
            val white = ColorStateList.valueOf(Color.WHITE)
            button.backgroundTintList = ColorStateList.valueOf(ThemeUi.color(button.context, "color_brand", BLURPLE))
            button.setTextColor(white)
            button.iconTint = white
        }

        /** Undoes [blendIn], when a profile's colors are taken away. */
        fun blendOut(parent: View) {
            for (kind in kinds) {
                val button = parent.findViewById<MaterialButton>(kind.id) ?: continue
                val before = button.tag as? Before ?: continue
                fill(button)
                before.restoreShadow(button)
            }
        }

        /**
         * Fills the buttons in [parent] with [card], the color of the cards on a profile with its own colors. Those
         * colors can arrive before or after the buttons are made over, so both call this. Buttons with Discord's own
         * look are left alone.
         */
        fun blendIn(parent: View, card: Int) {
            for (kind in kinds) {
                val button = parent.findViewById<MaterialButton>(kind.id) ?: continue
                if (button.tag !is Before || button.backgroundTintList?.defaultColor == card) continue
                val text = ColorStateList.valueOf(ModernColors.strong(button.context))
                button.backgroundTintList = ColorStateList.valueOf(card)
                button.setTextColor(text)
                button.iconTint = text
                // The shadow would show through.
                button.stateListAnimator = null
                button.elevation = 0f
            }
        }
    }
}
