package com.github.yutaplug.fixes.fakenitro

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.discord.widgets.user.profile.UserProfileHeaderView
import com.discord.widgets.user.profile.UserProfileHeaderViewModel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.activities.AvatarDecorations
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.profilestyles.ProfileLooks
import com.google.android.flexbox.FlexboxLayout
import com.lytefast.flexinput.R
import de.robv.android.xposed.XC_MethodHook
import java.util.Collections
import java.util.WeakHashMap

/**
 * Labels under the name on profiles that tell whether the avatar, banner, decoration and colors shown are Discord's or
 * come from the other Fake Nitro options. Tapping one shows the other version ([ProfileSources]) until the profile is
 * closed. The options themselves draw both; this only has the labels.
 */
internal class SourceLabelsFix :
    Fix(
        "NitroSources",
        "Real or fake on profiles",
        "Labels on profiles tell whether the avatar, banner, decoration and colors are Discord's or from UserPFP, USRBG, " +
            "Decor or hidden colors. Tap one to switch between the two. Only shows for what someone has a fake one of, " +
            "and needs the options for those to be on.",
    ) {
    private val sheetHeaderId by lazy { Utils.getResId("user_sheet_profile_header_view", "id") }
    private val nameWrapId by lazy { Utils.getResId("user_profile_header_name_wrap", "id") }

    /** The labels of the open profiles. */
    private val rows: MutableSet<LabelRow> = Collections.newSetFromMap(WeakHashMap())

    override fun start(context: Context) {
        ProfileSources.start { userId ->
            for (row in ArrayList(rows)) if (row.state?.user?.id == userId) update(row)
        }
        patcher.patch(
            UserProfileHeaderView::class.java
                .getDeclaredMethod("updateViewState", UserProfileHeaderViewModel.ViewState.Loaded::class.java),
            object : XC_MethodHook() {
                override fun afterHookedMethod(call: MethodHookParam) {
                    val header = call.thisObject as UserProfileHeaderView
                    if (header.id != sheetHeaderId) return
                    val names = header.findViewById<LinearLayout>(nameWrapId) ?: return
                    val row = names.findViewWithTag<LabelRow>(TAG) ?: add(names)
                    row.state = call.args[0] as UserProfileHeaderViewModel.ViewState.Loaded
                    update(row)
                }
            },
        )
    }

    override fun stop(context: Context) {
        ProfileSources.stop()
        for (row in ArrayList(rows)) (row.parent as? ViewGroup)?.removeView(row)
        rows.clear()
    }

    private fun add(names: LinearLayout): LabelRow {
        val row = LabelRow(names.context, ::switch)
        row.tag = TAG
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.topMargin = ThemeUi.dp(names.context, 6)
        names.addView(row, params)
        rows.add(row)
        return row
    }

    private fun update(row: LabelRow) {
        try {
            row.show(labelsOf(row.state ?: return))
        } catch (e: Throwable) {
            logger.error("Couldn't show where a profile's looks are from", e)
        }
    }

    /** The parts this person has another version of, and whether that's the one shown. */
    private fun labelsOf(state: UserProfileHeaderViewModel.ViewState.Loaded): List<Pair<ProfilePart, Boolean>> {
        val user = state.user
        val member = state.guildMember
        val out = ArrayList<Pair<ProfilePart, Boolean>>(4)
        // A picture for one server is always shown, so there's nothing to switch then.
        if (UserPfpFix.pictureOf(user.id) != null && member?.hasAvatar() != true) {
            out.add(ProfilePart.AVATAR to !ProfileSources.isSwitched(ProfilePart.AVATAR, user.id))
        }
        fun add(part: ProfilePart, own: Any?, other: Any?) {
            if (other != null) out.add(part to ProfileSources.showsOther(part, user.id, own, other))
        }
        if (state.isProfileLoaded && member?.hasBanner() != true) {
            add(ProfilePart.BANNER, state.banner, UserBgFix.bannerOf(user.id))
        }
        add(
            ProfilePart.DECORATION,
            AvatarDecorations.asset(member) ?: AvatarDecorations.asset(user),
            DecorFix.decorationOf(user.id),
        )
        if (ProfileLooks.paintsColors) {
            val look = ProfileLooks.get(user.id, member?.guildId ?: 0L)
            add(ProfilePart.COLORS, look?.themeColors, look?.hiddenColors)
        }
        return out
    }

    private fun switch(row: LabelRow, part: ProfilePart) {
        val state = row.state ?: return
        val userId = state.user.id
        ProfileSources.switch(part, userId)
        // Taking the colors away gives the header its old ones back, so before Discord sets it up.
        if (part == ProfilePart.COLORS) ProfileLooks.tell(userId)
        var at: View? = row
        while (at != null && at !is UserProfileHeaderView) at = at.parent as? View
        (at as? UserProfileHeaderView)?.updateViewState(state)
    }

    @SuppressLint("ViewConstructor")
    private class LabelRow(context: Context, private val onTap: (LabelRow, ProfilePart) -> Unit) : FlexboxLayout(context, null) {
        /** What the profile shows now. */
        var state: UserProfileHeaderViewModel.ViewState.Loaded? = null
        private var shown: List<Pair<ProfilePart, Boolean>> = emptyList()

        init {
            flexWrap = WRAP
            visibility = View.GONE
        }

        /** Runs each time the header is set up, which is often for the same labels. */
        fun show(labels: List<Pair<ProfilePart, Boolean>>) {
            if (labels == shown) return
            shown = labels
            removeAllViews()
            visibility = if (labels.isEmpty()) View.GONE else View.VISIBLE
            val gap = ThemeUi.dp(context, 6)
            for ((part, isOther) in labels) {
                val params = LayoutParams(
                    ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
                params.setMargins(0, gap, 0, 0)
                params.marginEnd = gap
                addView(label(part, isOther), params)
            }
        }

        private fun label(part: ProfilePart, isOther: Boolean): View {
            val label = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
            label.text = "${part.title}: ${if (isOther) part.source else "Discord"}"
            label.contentDescription = "${label.text}. Tap to see ${if (isOther) "Discord's" else "the one from ${part.source}"}"
            label.textSize = 12f
            label.includeFontPadding = false
            label.setTextColor(ThemeUi.color(context, "colorTextNormal", label.currentTextColor))
            val side = ThemeUi.dp(context, 8)
            val ends = ThemeUi.dp(context, 7)
            label.setPadding(side, ends, side, ends)
            label.background = RippleDrawable(
                ColorStateList.valueOf(ModernColors.pressed(context)),
                shape(ModernColors.button(context)),
                shape(Color.WHITE),
            )
            label.setOnClickListener { onTap(this, part) }
            return label
        }

        private fun shape(color: Int) = GradientDrawable().apply {
            cornerRadius = ThemeUi.dp(context, 8).toFloat()
            setColor(color)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            state?.user?.id?.let { ProfileSources.forget(it) }
        }
    }

    private companion object {
        const val TAG = "fixes_nitro_sources"

        /** Flexbox's value, which this version has no name for. */
        const val WRAP = 1
    }
}
