package com.github.yutaplug.fixes.modernlayout

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.Guideline
import com.aliucord.Utils
import com.discord.utilities.images.MGImages
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.squareavatars.AvatarShape
import com.github.yutaplug.fixes.messagemenu.MenuRows

/** The top of a channel's or a thread's menu, smaller and without a line. [icon] and [title] are its views' ids. */
internal class MenuHeader(list: LinearLayout, rows: MenuRows, icon: String, title: String) {
    private val context = list.context
    private val icon: ImageView? = list.findViewById(Utils.getResId(icon, "id"))

    init {
        // The line under the header.
        list.getChildAt(1)?.let { if (rows.isTop(it)) it.visibility = View.GONE }
        list.findViewById<TextView>(Utils.getResId(title, "id"))?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        list.findViewById<Guideline>(Utils.getResId("uikit_sheet_header_guideline", "id"))
            ?.setGuidelineBegin(ThemeUi.dp(context, SheetCards.SIDE + ICON_SIZE + ICON_SPACE))
        shrinkIcon()
    }

    private fun shrinkIcon() {
        val icon = icon ?: return
        // Between the menu's edge and the title, so these margins are its place.
        val frame = icon.parent as? View ?: return
        val params = frame.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        params.width = ThemeUi.dp(context, ICON_SIZE)
        params.height = params.width
        params.marginStart = ThemeUi.dp(context, SheetCards.SIDE)
        params.marginEnd = ThemeUi.dp(context, ICON_SPACE)
        frame.layoutParams = params
        icon.layoutParams = icon.layoutParams.also {
            it.width = params.width
            it.height = params.height
        }
    }

    /** A server's icon is a rounded square. The one of a DM is a profile picture. */
    fun shapeIcon(inServer: Boolean) {
        val icon = icon ?: return
        if (inServer) {
            MGImages.setRoundingParams(icon, ThemeUi.dp(context, 14).toFloat(), false, null, null, null)
        } else {
            AvatarShape.applyOrRound(icon)
        }
    }

    private companion object {
        const val ICON_SIZE = 48
        const val ICON_SPACE = 12
    }
}
