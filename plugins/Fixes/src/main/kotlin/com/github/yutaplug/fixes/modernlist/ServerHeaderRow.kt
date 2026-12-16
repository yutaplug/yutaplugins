package com.github.yutaplug.fixes.modernlist

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.search.WidgetSearch
import com.discord.widgets.servers.guildboost.WidgetGuildBoost
import com.github.yutaplug.fixes.ThemeUi
import com.lytefast.flexinput.R

/** What the top of a server's channel list shows. Equal content isn't drawn again. */
internal data class ServerHeaderItem(
    val guildId: Long,
    val name: String,
    /** A drawable of Discord's, or 0. */
    val badge: Int,
    val members: Int,
    val discoverable: Boolean,
    val canInvite: Boolean,
    val showsBoosts: Boolean,
    val boosts: Int,
    /** The boosts the next level needs, or 0 when there's none or it isn't known. */
    val goal: Int,
    val boostPercent: Int,
    /** Whether a line closes the header; not when the next row is one. */
    val endsWithLine: Boolean,
) : ChannelListItem {
    override fun getKey(): String = "fixes_server_header"

    override fun getType(): Int = TYPE

    companion object {
        /** Discord's own types end at 22; 7301 is the Browse Channels row. */
        const val TYPE = 7302
    }
}

/**
 * Draws [ServerHeaderItem]: name, members, Search and invite buttons, boosts. Built inside Discord's category row,
 * emptied, as the list only makes rows from a layout.
 */
internal class ServerHeaderRow(private val list: WidgetChannelsListAdapter) :
    WidgetChannelsListAdapter.Item(Utils.getResId("widget_channels_list_item_category", "layout"), list) {
    private val context: Context = itemView.context
    private val search by lazy { WidgetSearch::class.java.getField("Companion").get(null) as WidgetSearch.Companion }
    private val strong = ThemeUi.color(context, "colorInteractiveActive", Color.WHITE)
    private val name = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val about = TextView(context, null, 0, R.i.UiKit_TextView_Subtext)
    private val invite = ImageView(context)
    private val boosts = BoostBar(context)
    private val boostLine = line()
    private val lastLine = line()
    private var guildId = 0L

    init {
        val root = itemView as LinearLayout
        root.removeAllViews()
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.NO_GRAVITY
        root.background = null
        root.setPadding(dp(16), dp(12), dp(16), 0)
        (root.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            it.topMargin = 0
            root.layoutParams = it
        }

        name.textSize = 20f
        name.setTextColor(strong)
        name.setSingleLine()
        name.ellipsize = TextUtils.TruncateAt.END
        name.compoundDrawablePadding = dp(4)
        about.textSize = 14f
        about.setTextColor(ThemeUi.color(context, "colorChannelDefault", Color.GRAY))
        about.setSingleLine()
        val openServer = View.OnClickListener { ModernListFix.openServerSheet(list) }
        name.setOnClickListener(openServer)
        about.setOnClickListener(openServer)
        boosts.setOnClickListener { WidgetGuildBoost.create(it.context, guildId) }

        root.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(about, full(ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(buttons(), full(dp(40)).apply { topMargin = dp(10) })
        root.addView(boostLine, lineParams())
        root.addView(boosts, full(dp(38)))
        root.addView(lastLine, lineParams())
    }

    private fun buttons(): View {
        val label = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
            setText(Utils.getResId("search", "string"))
            textSize = 16f
            setTextColor(strong)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            compoundDrawablePadding = dp(6)
            val glass = ModernListFix.icon("ic_list_search", strong)
            glass?.setBounds(0, 0, dp(20), dp(20))
            setCompoundDrawablesRelative(glass, null, null, null)
        }
        val searchButton = FrameLayout(context).apply {
            background = buttonBackground()
            setOnClickListener { search.launchForGuild(guildId, it.context) }
            addView(
                label,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER),
            )
        }
        invite.apply {
            background = buttonBackground()
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setImageDrawable(ModernListFix.icon("ic_invite_people", strong))
            contentDescription = context.getString(Utils.getResId("invite_members", "string"))
            setOnClickListener { ModernListFix.invite(list, it) }
        }
        return LinearLayout(context).apply {
            addView(searchButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(invite, LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = dp(12) })
        }
    }

    override fun onConfigure(position: Int, item: ChannelListItem) {
        super.onConfigure(position, item)
        if (item !is ServerHeaderItem) return
        guildId = item.guildId
        name.text = item.name
        name.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, afterName(item), null)
        val members = when (item.members) {
            0 -> ""
            1 -> "1 Member"
            else -> String.format("%,d Members", item.members)
        }
        val text = when {
            !item.discoverable -> members
            members.isEmpty() -> "Discoverable"
            else -> "$members  •  Discoverable"
        }
        about.text = text
        about.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        invite.visibility = if (item.canInvite) View.VISIBLE else View.GONE
        val boostsShown = if (item.showsBoosts) View.VISIBLE else View.GONE
        boostLine.visibility = boostsShown
        boosts.visibility = boostsShown
        if (item.showsBoosts) boosts.show(item.boosts, item.goal, item.boostPercent)
        lastLine.visibility = if (item.endsWithLine) View.VISIBLE else View.GONE
    }

    /** The server's badge and an arrow, as one drawable after the name: a long name is then cut off before them. */
    private fun afterName(item: ServerHeaderItem): Drawable? {
        val arrow = ModernListFix.icon("ic_small_chevron_right", strong) ?: return null
        val badge = when {
            item.badge != 0 -> ContextCompat.getDrawable(context, item.badge)
            item.discoverable -> ModernListFix.icon("ic_server_globe", strong)
            else -> null
        }
        val size = dp(18)
        if (badge == null) return Sized(arrayOf(arrow), size, size)
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        return Sized(if (rtl) arrayOf(arrow, badge) else arrayOf(badge, arrow), size * 2, size).apply {
            setLayerInset(0, 0, 0, size, 0)
            setLayerInset(1, size, 0, 0, 0)
        }
    }

    private class Sized(layers: Array<Drawable>, private val w: Int, private val h: Int) : LayerDrawable(layers) {
        override fun getIntrinsicWidth() = w

        override fun getIntrinsicHeight() = h
    }

    private fun buttonBackground(): Drawable {
        val shape = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(ThemeUi.color(context, "colorBackgroundModifierHover", 0x664F545C))
        }
        return RippleDrawable(ColorStateList.valueOf(0x33808080), shape, null)
    }

    private fun line() = View(context).apply {
        setBackgroundColor(ThemeUi.color(context, "colorBackgroundModifierAccent", 0x7A4F545C))
    }

    private fun lineParams() = full(Math.max(1, dp(1))).apply {
        topMargin = dp(12)
        bottomMargin = dp(12)
    }

    private fun full(height: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)

    private fun dp(value: Int) = ThemeUi.dp(context, value)
}
