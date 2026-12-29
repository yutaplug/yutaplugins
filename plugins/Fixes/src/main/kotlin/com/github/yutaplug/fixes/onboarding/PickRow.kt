package com.github.yutaplug.fixes.onboarding

import android.content.Context
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi

/** 126.21's select menu row: an icon, a title over a description, a checkbox and a line under it. */
internal class PickRow(context: Context, titleText: CharSequence, descriptionText: CharSequence) {
    val view: View = LayoutInflater.from(context)
        .inflate(Utils.getResId("widget_select_component_bottom_sheet_item", "layout"), null, false)
    val icon: SimpleDraweeView = part("select_component_sheet_item_icon")
    val title: TextView = part("select_component_sheet_item_title")
    val description: TextView = part("select_component_sheet_item_description")
    val check: CheckBox = part("select_component_sheet_item_selected")

    /** The line under the row, from its title on. */
    private val line: View = part("select_component_sheet_item_divider_icon")

    var lineShown: Boolean
        get() = line.visibility == View.VISIBLE
        set(shown) {
            line.visibility = if (shown) View.VISIBLE else View.GONE
        }

    init {
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        part<View>("select_component_sheet_item_divider").visibility = View.GONE
        lineShown = false
        title.text = titleText
        if (descriptionText.isEmpty()) {
            // The description has the row's bottom padding.
            description.visibility = View.GONE
            title.setPadding(0, title.paddingTop, 0, ThemeUi.dp(context, 16))
        } else {
            description.text = descriptionText
        }
    }

    /** For a row without an icon: its text and [line] start at the row's own margin. */
    fun withoutIcon() {
        icon.visibility = View.GONE
        val start = ThemeUi.dp(view.context, 16)
        (line.layoutParams as ViewGroup.MarginLayoutParams).marginStart = start
    }

    private fun <T : View> part(name: String): T = view.findViewById(Utils.getResId(name, "id"))

    companion object {
        /** A rounded box in the cards' color, whose rows are cut to its corners. */
        fun card(context: Context): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(context, Utils.getResId("drawable_rect_rounded_bg_secondary", "drawable"))
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                val side = ThemeUi.dp(context, 12)
                setMargins(side, 0, side, ThemeUi.dp(context, 16))
            }
        }

        /** One of Fixes' own icons, in [color], or in its own colors without one. */
        fun ownIcon(resources: Resources?, name: String, color: Int?): Drawable? {
            val id = resources?.getIdentifier(name, "drawable", "com.github.yutaplug.fixes") ?: 0
            if (resources == null || id == 0) return null
            return ResourcesCompat.getDrawable(resources, id, null)?.mutate()?.apply { if (color != null) setTint(color) }
        }

        /** One of Discord's icons, in [color]. */
        fun discordIcon(context: Context, name: String, color: Int): Drawable? {
            val id = Utils.getResId(name, "drawable")
            if (id == 0) return null
            return ContextCompat.getDrawable(context, id)?.mutate()?.apply { setTint(color) }
        }
    }
}
