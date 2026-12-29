package com.github.yutaplug.fixes.layout

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.CardPiece
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.modernlayout.ModernShapes

/**
 * Fixes' own settings on rounded cards, one for each option with what belongs to it. It hooks nothing: the settings'
 * pages ask it while they're made ([started]).
 */
internal class SettingsCardsFix :
    Fix(
        "SettingsCards",
        "Fixes settings on cards",
        "Puts each option in Fixes' settings on a rounded card of its own.",
    ) {
    override val alsoReplaces get() = listOf("Cards")

    override fun start(context: Context) {}

    override fun stop(context: Context) {}

    /** Has [fill] add its views to a new card in [page], or to the page itself while this is off. */
    inline fun card(page: LinearLayout, fill: (LinearLayout) -> Unit) {
        if (!started) {
            fill(page)
            return
        }
        val card = LinearLayout(page.context)
        card.orientation = LinearLayout.VERTICAL
        fill(card)
        dress(card, page)
        page.addView(card)
    }

    /** Makes [view], which is in [page] or will be, a card. Nothing while this is off. */
    fun dress(view: View, page: LinearLayout) {
        if (!started) return
        val context = view.context
        val old = view.layoutParams
        val params = old as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        // Aliucord's pages have room at their sides, unless a page took it away.
        val side = if (page.paddingLeft > 0) 0 else ThemeUi.dp(context, 12)
        params.setMargins(side, 0, side, ThemeUi.dp(context, 8))
        view.layoutParams = params
        val radius = ThemeUi.dp(context, 16).toFloat()
        if (view is TextView) {
            // It lights up itself when it's pressed.
            view.background = ModernShapes.pressable(
                context,
                CardPiece(ModernColors.card(context), radius, first = true, last = true),
                CardPiece(Color.WHITE, radius, first = true, last = true),
            )
            return
        }
        view.background = GradientDrawable().apply {
            cornerRadius = radius
            setColor(ModernColors.card(context))
        }
        // What lights up in it is cut off at its corners.
        view.clipToOutline = true
    }
}
