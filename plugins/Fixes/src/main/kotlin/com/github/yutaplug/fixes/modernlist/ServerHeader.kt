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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.widgets.search.WidgetSearch
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.CardColorsFix
import com.github.yutaplug.fixes.modernlayout.CardPart
import com.lytefast.flexinput.R

/** What [ServerHeader] shows. Equal content isn't drawn again. */
internal data class ServerSummary(
    val guildId: Long,
    val name: String,
    /** A drawable of Discord's, or 0. */
    val badge: Int,
    /** The kind whose badge is shown when [badge] is 0, or null. */
    val kindIcon: ServerKind?,
    /** The line under the name, or empty for none. */
    val about: String,
    val canSearch: Boolean,
    val canInvite: Boolean,
    /** How many events there are, or -1 for no Events button. */
    val events: Int,
    /** Whether the name and [about] are on the banner instead ([BannerLabel]). */
    val onBanner: Boolean,
)

/**
 * The server's name, members, and Search, invite and Events buttons. Sits in the list's app bar under the banner, where the
 * DM list has its own header: the banner scrolls away above it, and it stops at the top by itself.
 */
internal class ServerHeader(context: Context) : LinearLayout(context) {
    private val spacing = ModernListFix.spacing()
    private val strong = ThemeUi.color(context, "colorInteractiveActive", Color.WHITE)
    private val name = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val about = TextView(context, null, 0, R.i.UiKit_TextView_Subtext)

    /** The name and [about], which open the server's sheet along their whole width, like in newer Discord. */
    private val top = LinearLayout(context)
    private val search: View = searchButton()
    private val invite: ImageView = inviteButton()
    private val eventsLabel = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
    private val events: View = eventsButton()
    private val buttons = LinearLayout(context)

    /** The banner's height and its area's, as Discord made them. */
    var bannerMaxHeight = 0
    var bannerAreaHeight = LayoutParams.MATCH_PARENT

    var shown: ServerSummary? = null
        private set

    init {
        tag = TAG
        orientation = VERTICAL
        setPadding(0, 0, 0, dp(spacing.underLine))

        name.textSize = 20f
        name.setTextColor(strong)
        name.setSingleLine()
        name.ellipsize = TextUtils.TruncateAt.END
        name.includeFontPadding = false
        name.compoundDrawablePadding = dp(4)
        about.textSize = 14f
        about.setTextColor(ThemeUi.color(context, "colorChannelDefault", Color.GRAY))
        about.setSingleLine()
        about.ellipsize = TextUtils.TruncateAt.END
        top.orientation = VERTICAL
        top.setOnClickListener { ModernListFix.openServerSheet(this) }
        top.addView(name, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        top.addView(about, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        buttons.addView(search, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        buttons.addView(invite, LayoutParams(dp(32), LayoutParams.MATCH_PARENT))
        buttons.addView(events, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))

        val side = dp(16)
        addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, dp(32)).apply { setMargins(side, 0, side, 0) })
        addView(
            line(context),
            LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply { setMargins(side, dp(spacing.aboveLine), side, 0) },
        )
    }

    fun show(server: ServerSummary) {
        if (server == shown) return
        shown = server
        name.text = server.name
        name.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, afterName(server), null)
        about.text = server.about
        name.visibility = visibleIf(!server.onBanner)
        about.visibility = visibleIf(server.about.isNotEmpty() && !server.onBanner)
        val hasButtons = server.canSearch || server.canInvite || server.events >= 0
        // With the name on the banner, the room above the buttons is the banner's (ModernListFix).
        top.visibility = visibleIf(!server.onBanner)
        top.setPadding(dp(16), dp(spacing.underBanner), dp(16), if (hasButtons) dp(spacing.aboveButtons) else 0)
        search.visibility = visibleIf(server.canSearch)
        invite.visibility = visibleIf(server.canInvite)
        events.visibility = visibleIf(server.events >= 0)
        eventsLabel.text = if (server.events > 0) server.events.toString() else ""
        eventsLabel.compoundDrawablePadding = if (server.events > 0) dp(4) else 0
        placeSmall(invite, isFirst = !server.canSearch)
        placeSmall(events, isFirst = !server.canSearch && !server.canInvite)
        buttons.visibility = visibleIf(hasButtons)
    }

    /** The invite and Events buttons keep their own small width, next to Search or without it. */
    private fun placeSmall(button: View, isFirst: Boolean) {
        button.layoutParams = (button.layoutParams as LayoutParams).apply {
            marginStart = if (isFirst) 0 else dp(10)
        }
    }

    private fun searchButton(): View {
        val label = TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
            setText(Utils.getResId("search", "string"))
            textSize = 14f
            setTextColor(strong)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            compoundDrawablePadding = dp(6)
            val glass = ModernListFix.matchingIcon(context, "ic_list_search", "ic_search_white_24dp", strong)
            glass?.setBounds(0, 0, dp(18), dp(18))
            setCompoundDrawablesRelative(glass, null, null, null)
        }
        return FrameLayout(context).apply {
            background = buttonBackground()
            setOnClickListener {
                val server = shown ?: return@setOnClickListener
                (WidgetSearch::class.java.getField("Companion").get(null) as WidgetSearch.Companion).launchForGuild(server.guildId, it.context)
            }
            addView(
                label,
                FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.CENTER),
            )
        }
    }

    private fun inviteButton() = ImageView(context).apply {
        background = buttonBackground()
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(7), dp(7), dp(7), dp(7))
        setImageDrawable(ModernListFix.matchingIcon(context, "ic_invite_people", "ic_guild_invite_24dp", strong))
        contentDescription = context.getString(Utils.getResId("invite_members", "string"))
        setOnClickListener { button -> shown?.let { ModernListFix.openInvite(button, it.guildId) } }
        setOnLongClickListener {
            ModernListFix.copyInvite(it)
            true
        }
    }

    /** What Discord's Events row does, with its count of events after the icon. */
    private fun eventsButton(): View {
        val calendar = ModernListFix.matchingIcon(context, "ic_server_events", "ic_event_24dp", strong)
        calendar?.setBounds(0, 0, dp(18), dp(18))
        eventsLabel.textSize = 14f
        eventsLabel.setTextColor(strong)
        eventsLabel.gravity = Gravity.CENTER_VERTICAL
        eventsLabel.maxLines = 1
        eventsLabel.setCompoundDrawablesRelative(calendar, null, null, null)
        return FrameLayout(context).apply {
            background = buttonBackground()
            setPadding(dp(7), 0, dp(7), 0)
            contentDescription = context.getString(Utils.getResId("guild_events", "string"))
            setOnClickListener { button -> shown?.let { ModernListFix.openEvents(button, it.guildId) } }
            addView(
                eventsLabel,
                FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.CENTER),
            )
        }
    }

    /** The server's badge and an arrow, as one drawable after the name: a long name is then cut off before them. */
    private fun afterName(server: ServerSummary): Drawable? {
        val arrow = ModernListFix.matchingIcon(context, "ic_small_chevron_right", "ic_arrow_right_24dp", strong) ?: return null
        val badge = when {
            server.badge != 0 -> ContextCompat.getDrawable(context, server.badge)
            server.kindIcon != null -> server.kindIcon.badge(strong)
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
            setColor(CardColorsFix.fill(CardPart.BUTTON, context, "colorBackgroundSecondary") ?: ThemeUi.faint(context))
        }
        return RippleDrawable(ColorStateList.valueOf(0x33808080), shape, null)
    }

    private fun visibleIf(condition: Boolean) = if (condition) View.VISIBLE else View.GONE

    private fun dp(value: Int) = ThemeUi.dp(context, value)

    companion object {
        const val TAG = "fixes_server_header"

        fun line(context: Context) = View(context).apply { setBackgroundColor(ThemeUi.faint(context)) }
    }
}
