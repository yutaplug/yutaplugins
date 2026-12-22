package com.github.yutaplug.fixes.modernlist

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.stores.StoreStream
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheetViewModel
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/**
 * A server's [ServerKind] in its sheet: its badge before the name, where Discord has the verified and partnered ones,
 * and "Community Server" before the member counts.
 */
internal object SheetKind {
    private const val PILL_TAG = "fixes_server_kind"

    /** After Discord fills the sheet. It does that again for every change, and sets the badge's view each time. */
    fun show(sheet: View, loaded: WidgetGuildProfileSheetViewModel.ViewState.Loaded) {
        val guild = StoreStream.getGuilds().getGuild(loaded.guildId)
        val kind = guild?.let { ServerKind.of(it) }
        val counts = sheet.findViewById<View>(Utils.getResId("guild_profile_sheet_online_count", "id"))?.parent as? LinearLayout ?: return
        val content = counts.parent as? LinearLayout ?: return
        val existing = content.findViewWithTag<TextView>(PILL_TAG)
        if (kind == null) {
            existing?.visibility = View.GONE
            return
        }
        if (loaded.verifiedPartneredIconRes == null) {
            sheet.findViewById<ImageView>(Utils.getResId("guild_profile_sheet_guild_verified_premium_icon", "id"))?.let { badge ->
                val boosts = BoostBadge.of(guild)
                badge.setImageDrawable(
                    if (boosts != 0) ContextCompat.getDrawable(sheet.context, boosts) else kind.badge(strong(sheet.context)),
                )
                badge.visibility = View.VISIBLE
            }
        }
        val pill = existing ?: pill(sheet.context)
        pill.visibility = View.VISIBLE
        val text = "${kind.label} Server"
        if (pill.text.toString() != text) {
            pill.text = text
            val badge = kind.badge(strong(sheet.context))
            val size = ThemeUi.dp(sheet.context, 16)
            badge?.setBounds(0, 0, size, size)
            pill.setCompoundDrawablesRelative(badge, null, null, null)
        }
        place(pill, counts, content)
    }

    /** Before the counts, or on a line of its own above them when the three don't fit. */
    private fun place(pill: TextView, counts: LinearLayout, content: LinearLayout) {
        val anySize = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val gap = ThemeUi.dp(pill.context, 12)
        (pill.parent as? ViewGroup)?.removeView(pill)
        val width = if (content.width > 0) content.width else content.resources.displayMetrics.widthPixels
        val room = width - content.paddingLeft - content.paddingRight
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        // Measured in its place: outside of the sheet, its width leaves out the badge.
        params.marginEnd = gap
        counts.addView(pill, 0, params)
        counts.measure(anySize, anySize)
        if (counts.measuredWidth <= room) return
        counts.removeView(pill)
        val ownLine = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ownLine.topMargin = ThemeUi.dp(pill.context, 8)
        content.addView(pill, content.indexOfChild(counts), ownLine)
    }

    private fun pill(context: Context) = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
        tag = PILL_TAG
        textSize = 12f
        setTextColor(strong(context))
        setSingleLine()
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        compoundDrawablePadding = ThemeUi.dp(context, 4)
        val side = ThemeUi.dp(context, 8)
        val edge = ThemeUi.dp(context, 4)
        setPadding(side, edge, side, edge)
        background = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 12).toFloat()
            setColor(ThemeUi.faint(context))
        }
    }

    private fun strong(context: Context) = ThemeUi.color(context, "colorInteractiveActive", Color.WHITE)
}
