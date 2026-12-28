package com.github.yutaplug.fixes.statusbubble

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.activity.Activity
import com.discord.utilities.font.FontUtils
import com.discord.utilities.presence.PresenceUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.widgets.user.WidgetUserSetCustomStatus
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.onboarding.PickRow
import java.util.WeakHashMap

/**
 * Newer Discord's bubble with your custom status, next to your avatar on the settings screen. It takes the place of the
 * status under your name there, and opens Discord's own custom status screen. Filled in whenever Discord sets the
 * header up, which it also does when your status changes.
 */
internal class StatusBubbleFix :
    Fix(
        "StatusBubble",
        "Status bubble in settings",
        "Your custom status is in a bubble next to your avatar in the settings, like in newer Discord. Tap it to set or " +
            "change your status.",
    ) {
    private val headerId by lazy { Utils.getResId("user_settings_profile_header_view", "id") }
    private val avatarId by lazy { Utils.getResId("large_avatar", "id") }
    private val badgesId by lazy { Utils.getResId("user_profile_header_badges_recycler", "id") }
    private val statusId by lazy { Utils.getResId("user_profile_header_custom_status", "id") }

    /** Discord's own text for a status, with its emoji. */
    private val statusText by lazy {
        UserProfileHeaderView::class.java
            .getDeclaredMethod("getCustomStatusDraweeSpanStringBuilder", Activity::class.java, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }
    }

    /** The headers with a bubble, and whether Discord shows a status in them. */
    private val headers = WeakHashMap<UserProfileHeaderView, Boolean>()

    override fun start(context: Context) {
        patcher.patch(
            UserProfileHeaderView::class.java
                .getDeclaredMethod("updateViewState", UserProfileHeaderViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                val header = call.thisObject as UserProfileHeaderView
                if (header.id != headerId) return@Hook
                val state = call.args[0] as UserProfileHeaderViewModel.ViewState.Loaded
                // The page that edits your profile has a header with the same id.
                if (state.editable) return@Hook
                try {
                    show(header, state)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the status bubble", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for ((header, hasStatus) in ArrayList(headers.entries)) {
            header.findViewWithTag<View>(TAG)?.let { (it.parent as? ViewGroup)?.removeView(it) }
            if (hasStatus) header.findViewById<View>(statusId)?.visibility = View.VISIBLE
        }
        headers.clear()
    }

    private fun show(header: UserProfileHeaderView, state: UserProfileHeaderViewModel.ViewState.Loaded) {
        val bubble = header.findViewWithTag<SimpleDraweeSpanTextView>(TAG) ?: add(header) ?: return
        val status = state.presence?.let { PresenceUtils.INSTANCE.getCustomStatusActivity(it) }
        headers[header] = status != null
        header.findViewById<View>(statusId)?.visibility = View.GONE
        val text = status?.let { statusText.invoke(header, it, state.allowAnimatedEmojis) as DraweeSpanStringBuilder }
        if (text != null && text.isNotEmpty()) {
            bubble.setCompoundDrawablesRelative(null, null, null, null)
            bubble.setTypeface(font(bubble.context), Typeface.NORMAL)
            bubble.setDraweeSpanStringBuilder(text)
        } else {
            showPrompt(bubble)
        }
        makeRoomForBadges(header, bubble)
    }

    private fun showPrompt(bubble: SimpleDraweeSpanTextView) {
        val context = bubble.context
        // Or the last status' emoji would still be loaded for it.
        bubble.detachCurrentDraweeSpanStringBuilder()
        val color = bubble.currentTextColor
        val plus = if (plugin.hasNewIcons()) {
            PickRow.ownIcon(resources, "new_icon_circleplus_primary", color)
        } else {
            PickRow.discordIcon(context, "ic_add_circle", color)
        }
        val size = ThemeUi.dp(context, 18)
        plus?.setBounds(0, 0, size, size)
        bubble.setCompoundDrawablesRelative(plus, null, null, null)
        bubble.setTypeface(font(context), Typeface.ITALIC)
        bubble.setText(Utils.getResId("custom_status_set_custom_status", "string"))
    }

    /** Badges fill rows of three from the bottom right up, so with a second row the bubble ends before them. */
    private fun makeRoomForBadges(header: UserProfileHeaderView, bubble: View) {
        val badges = header.findViewById<RecyclerView>(badgesId)?.adapter?.itemCount ?: 0
        val before = if (badges > 3) badgesId else ConstraintLayout.LayoutParams.UNSET
        val params = bubble.layoutParams as ConstraintLayout.LayoutParams
        if (params.endToStart == before) return
        params.endToStart = before
        params.endToEnd = if (badges > 3) ConstraintLayout.LayoutParams.UNSET else ConstraintLayout.LayoutParams.PARENT_ID
        bubble.layoutParams = params
    }

    private fun add(header: UserProfileHeaderView): SimpleDraweeSpanTextView? {
        // Discord's header is a layout inside this view.
        val avatar = header.findViewById<View>(avatarId) ?: return null
        val inside = avatar.parent as? ConstraintLayout ?: return null
        val context = header.context
        val bubble = SimpleDraweeSpanTextView(context, null)
        bubble.tag = TAG
        bubble.textSize = 14f
        bubble.setTextColor(ThemeUi.color(context, "colorInteractiveActive", Color.WHITE))
        bubble.gravity = Gravity.CENTER_VERTICAL
        bubble.includeFontPadding = false
        bubble.maxLines = 2
        bubble.ellipsize = TextUtils.TruncateAt.END
        bubble.compoundDrawablePadding = ThemeUi.dp(context, 8)
        bubble.minimumHeight = ThemeUi.dp(context, BubbleShape.DOTS + 38)
        bubble.background = background(context)
        val side = ThemeUi.dp(context, 14)
        val ends = ThemeUi.dp(context, 9)
        bubble.setPaddingRelative(side, ThemeUi.dp(context, BubbleShape.DOTS) + ends, side, ends)
        bubble.setOnClickListener { openStatus(it) }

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
        inside.addView(bubble, params)
        return bubble
    }

    private fun background(context: Context): RippleDrawable {
        val density = context.resources.displayMetrics.density
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val faint = ThemeUi.faint(context)
        // The header's color, a little lighter. Never see-through: half of the bubble is on the banner.
        val behind = ThemeUi.color(context, "toolbarColor", 0xFF202225.toInt()) or (0xFF shl 24)
        val fill = ColorUtils.compositeColors(faint, behind)
        return RippleDrawable(
            ColorStateList.valueOf(0x33808080),
            BubbleShape(density, rtl, fill, ColorUtils.compositeColors(faint, fill)),
            BubbleShape(density, rtl, Color.WHITE, 0),
        )
    }

    private fun font(context: Context): Typeface? =
        FontUtils.INSTANCE.getThemedFont(context, ThemeUi.resourceId("font_primary_normal", "attr"))

    private fun openStatus(bubble: View) {
        try {
            val companion = WidgetUserSetCustomStatus::class.java.getField("Companion").get(null)
            (companion as WidgetUserSetCustomStatus.Companion).launch(bubble.context)
        } catch (e: Throwable) {
            logger.error("Couldn't open the custom status screen", e)
        }
    }

    private companion object {
        const val TAG = "fixes_status_bubble"
    }
}
