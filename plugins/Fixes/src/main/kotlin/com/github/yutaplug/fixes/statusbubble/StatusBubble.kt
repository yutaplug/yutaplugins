package com.github.yutaplug.fixes.statusbubble

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.Barrier
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.api.activity.Activity
import com.discord.utilities.font.FontUtils
import com.discord.utilities.presence.PresenceUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.widgets.user.WidgetUserSetCustomStatus
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.github.yutaplug.fixes.Fixes
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.CardColorsFix
import com.github.yutaplug.fixes.modernlayout.CardPart
import com.github.yutaplug.fixes.onboarding.PickRow

/**
 * The bubble with a custom status next to the avatar in one of Discord's profile headers, in place of the status under
 * the name. [behind] is the theme color of that header.
 */
@SuppressLint("ViewConstructor")
internal class StatusBubble private constructor(context: Context, private val behind: String) :
    SimpleDraweeSpanTextView(context, null) {
    private var hasStatus = false

    init {
        id = View.generateViewId()
        tag = TAG
        textSize = 14f
        setTextColor(ThemeUi.color(context, "colorInteractiveActive", Color.WHITE))
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        maxLines = SHORT_LINES
        ellipsize = TextUtils.TruncateAt.END
        minimumHeight = ThemeUi.dp(context, BubbleShape.DOTS + 38)
        background = shape(context, behind)
        val side = ThemeUi.dp(context, 14)
        val ends = ThemeUi.dp(context, 9)
        setPaddingRelative(side, ThemeUi.dp(context, BubbleShape.DOTS) + ends, side, ends)
        useFont(Typeface.NORMAL)
    }

    /** After another color was picked for it. */
    fun recolor() {
        background = shape(context, behind)
    }

    /** Shows the status in [state], and false when there's none. */
    fun show(header: UserProfileHeaderView, state: UserProfileHeaderViewModel.ViewState.Loaded): Boolean {
        val status = state.presence?.let { PresenceUtils.INSTANCE.getCustomStatusActivity(it) }
        hasStatus = status != null
        header.findViewById<View>(statusId)?.visibility = View.GONE
        val text = status?.let { statusText.invoke(header, it, state.allowAnimatedEmojis) as DraweeSpanStringBuilder }
        if (text == null || text.isEmpty()) return false
        setCompoundDrawablesRelative(null, null, null, null)
        useFont(Typeface.NORMAL)
        setDraweeSpanStringBuilder(text)
        return true
    }

    /** "Set a custom status", for your own bubble while you have none. */
    fun showPrompt(plugin: Fixes) {
        // Or the last status' emoji would still be loaded for it.
        detachCurrentDraweeSpanStringBuilder()
        val plus = if (plugin.hasNewIcons()) {
            PickRow.ownIcon(plugin.resources, "new_icon_circleplus_primary", currentTextColor)
        } else {
            PickRow.discordIcon(context, "ic_add_circle", currentTextColor)
        }
        val size = ThemeUi.dp(context, 18)
        plus?.setBounds(0, 0, size, size)
        compoundDrawablePadding = ThemeUi.dp(context, 8)
        setCompoundDrawablesRelative(plus, null, null, null)
        useFont(Typeface.ITALIC)
        setText(Utils.getResId("custom_status_set_custom_status", "string"))
    }

    /** A tap opens Discord's own custom status screen: for your own bubble. */
    fun editOnTap(logger: Logger) = setOnClickListener {
        try {
            val companion = WidgetUserSetCustomStatus::class.java.getField("Companion").get(null)
            (companion as WidgetUserSetCustomStatus.Companion).launch(context)
        } catch (e: Throwable) {
            logger.error("Couldn't open the custom status screen", e)
        }
    }

    private fun useFont(style: Int) =
        setTypeface(FontUtils.INSTANCE.getThemedFont(context, ThemeUi.resourceId("font_primary_normal", "attr")), style)

    /** The name moves down when the bubble needs more room than the avatar has. */
    fun pushNameDown() {
        val barrier = (parent as? View)?.findViewById<Barrier>(barrierId)
        barrier?.referencedIds = intArrayOf(avatarId, id)
    }

    /** A tap shows all of a long status. */
    fun openOnTap() {
        setOnClickListener { maxLines = if (maxLines == SHORT_LINES) Int.MAX_VALUE else SHORT_LINES }
    }

    /** Badges fill rows of three from the bottom right up, so with a second row the bubble ends before them. */
    fun makeRoomForBadges(header: UserProfileHeaderView) {
        val badges = header.findViewById<RecyclerView>(badgesId)?.adapter?.itemCount ?: 0
        val before = if (badges > 3) badgesId else ConstraintLayout.LayoutParams.UNSET
        val params = layoutParams as ConstraintLayout.LayoutParams
        if (params.endToStart == before) return
        params.endToStart = before
        params.endToEnd = if (badges > 3) ConstraintLayout.LayoutParams.UNSET else ConstraintLayout.LayoutParams.PARENT_ID
        layoutParams = params
    }

    companion object {
        private const val TAG = "fixes_status_bubble"
        private const val SHORT_LINES = 2

        private val avatarId by lazy { Utils.getResId("large_avatar", "id") }
        private val barrierId by lazy { Utils.getResId("large_avatar_barrier", "id") }
        private val badgesId by lazy { Utils.getResId("user_profile_header_badges_recycler", "id") }
        private val statusId by lazy { Utils.getResId("user_profile_header_custom_status", "id") }

        /** Discord's own text for a status, with its emoji. */
        private val statusText by lazy {
            UserProfileHeaderView::class.java
                .getDeclaredMethod("getCustomStatusDraweeSpanStringBuilder", Activity::class.java, Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }
        }

        fun of(header: View): StatusBubble? = header.findViewWithTag(TAG)

        /** Null when the header isn't as expected. */
        fun addTo(header: UserProfileHeaderView, behind: String): StatusBubble? {
            // Discord's header is a layout inside this view.
            val inside = header.findViewById<View>(avatarId)?.parent as? ConstraintLayout ?: return null
            val context = header.context
            val params = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.startToEnd = avatarId
            params.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            params.constrainedWidth = true
            params.horizontalBias = 0f
            // The avatar's middle is on the banner's end, and the bubble starts a little above that.
            params.topToTop = avatarId
            params.topMargin = ThemeUi.dp(context, 20)
            params.marginStart = ThemeUi.dp(context, 2)
            params.marginEnd = ThemeUi.dp(context, 16)
            return StatusBubble(context, behind).also { inside.addView(it, params) }
        }

        /** Takes the bubble out of [header] again, and shows Discord's own status. */
        fun removeFrom(header: View) {
            val bubble = of(header) ?: return
            header.findViewById<Barrier>(barrierId)?.referencedIds = intArrayOf(avatarId)
            (bubble.parent as? ViewGroup)?.removeView(bubble)
            if (bubble.hasStatus) header.findViewById<View>(statusId)?.visibility = View.VISIBLE
        }

        private fun shape(context: Context, behind: String): RippleDrawable {
            val density = context.resources.displayMetrics.density
            val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val faint = ThemeUi.faint(context)
            // A custom theme's background, or the header's color, a little lighter. Never see-through: half of the
            // bubble is on the banner.
            val under = ThemeUi.color(context, behind, 0xFF202225.toInt()) or (0xFF shl 24)
            val fill = CardColorsFix.fill(CardPart.BUBBLE, context, behind) ?: ColorUtils.compositeColors(faint, under)
            return RippleDrawable(
                ColorStateList.valueOf(0x33808080),
                BubbleShape(density, rtl, fill, ColorUtils.compositeColors(faint, fill)),
                BubbleShape(density, rtl, Color.WHITE, 0),
            )
        }
    }
}
