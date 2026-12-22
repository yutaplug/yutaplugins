package com.github.yutaplug.fixes.modernlist

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/**
 * The server's members and kind in a rounded label on its banner, under Discord's own name there. It has one color in
 * every theme, as the name does: what's behind it is the banner.
 */
internal object BannerLabel {
    private const val TAG = "fixes_banner_label"

    /** Shows [text] on [banner], with the badge of [kind] before it. An empty [text] hides the label. */
    fun show(banner: View, text: String, kind: ServerKind?) {
        val area = banner.parent as? FrameLayout ?: return
        val existing = area.findViewWithTag<TextView>(TAG)
        if (text.isEmpty()) {
            existing?.visibility = View.GONE
            return
        }
        val label = existing ?: make(area)
        label.visibility = View.VISIBLE
        label.text = text
        val drawable = kind?.badge(Color.WHITE)
        val size = ThemeUi.dp(area.context, 14)
        drawable?.setBounds(0, 0, size, size)
        label.setCompoundDrawablesRelative(drawable, null, null, null)
    }

    fun remove(banner: View) {
        val area = banner.parent as? ViewGroup ?: return
        area.findViewWithTag<View>(TAG)?.let { area.removeView(it) }
    }

    private fun make(area: FrameLayout): TextView {
        val context = area.context
        val label = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
            tag = TAG
            textSize = 12f
            setTextColor(Color.WHITE)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            compoundDrawablePadding = ThemeUi.dp(context, 4)
            val side = ThemeUi.dp(context, 8)
            val edge = ThemeUi.dp(context, 4)
            setPadding(side, edge, side, edge)
            background = GradientDrawable().apply {
                cornerRadius = ThemeUi.dp(context, 12).toFloat()
                // Not Utils.getResId: it caches by name only, and the audio player asks it for the attribute of this name.
                setColor(ContextCompat.getColor(context, context.resources.getIdentifier("primary_500", "color", "com.discord")))
            }
        }
        val params = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        val side = ThemeUi.dp(context, 16)
        // Right under the name, which is in the middle of the 56dp toolbar over the banner.
        params.setMargins(side, ThemeUi.dp(context, 46), side, 0)
        area.addView(label, params)
        return label
    }
}
