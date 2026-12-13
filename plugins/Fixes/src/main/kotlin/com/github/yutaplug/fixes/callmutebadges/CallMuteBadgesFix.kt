package com.github.yutaplug.fixes.callmutebadges

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreVoiceParticipants
import com.discord.views.VoiceUserView
import com.discord.widgets.voice.fullscreen.grid.PrivateCallGridView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * In a DM call without video, 126.21 draws each person as an avatar bubble (`VoiceUserView` in `PrivateCallGridView`)
 * that works out whether they're muted but only uses it for the ring, which looks the same as connected. This adds a
 * round badge in the bubble's bottom corner with the call list's own muted or deafened icon (deafened wins), set each
 * time the grid is given the call's people (once per change in the call).
 */
internal class CallMuteBadgesFix :
    Fix(
        "CallMuteBadges",
        "Muted and deafened in DM calls",
        "Shows a muted or deafened badge on people's avatars in DM and group DM calls without video, like newer Discord.",
    ) {
    /** The badges added, to take them away when the fix stops. Weak keys: they go with their call screen. */
    private val badges = WeakHashMap<ImageView, Boolean>()

    private val bubblesField by lazy {
        PrivateCallGridView::class.java.getDeclaredField("callUserViews").apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patcher.patch(
            PrivateCallGridView::class.java.getDeclaredMethod("configure", List::class.java),
            Hook { call ->
                try {
                    val people = call.args[0] as? List<*> ?: return@Hook
                    val bubbles = bubblesField.get(call.thisObject) as? Map<*, *> ?: return@Hook
                    for (person in people) {
                        val user = person as? StoreVoiceParticipants.VoiceUser ?: continue
                        val bubble = bubbles[user.user.id] as? VoiceUserView ?: continue
                        show(bubble, stateOf(user))
                    }
                } catch (e: Throwable) {
                    logger.error("Couldn't show who's muted in the call", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (badge in ArrayList(badges.keys)) (badge.parent as? ViewGroup)?.removeView(badge)
        badges.clear()
    }

    /** The icon's theme attribute for [user], or null when they're neither muted nor deafened (or not connected). */
    private fun stateOf(user: StoreVoiceParticipants.VoiceUser): String? {
        if (!user.isConnected) return null
        val state = user.voiceState ?: return null
        return when {
            state.b() || state.g() -> DEAFENED
            state.e() || state.h() || state.l() -> MUTED
            else -> null
        }
    }

    private fun show(bubble: VoiceUserView, icon: String?) {
        var badge = bubble.findViewWithTag<ImageView>(TAG)
        if (icon == null) {
            badge?.visibility = View.GONE
            return
        }
        if (badge == null) {
            badge = makeBadge(bubble.context)
            bubble.addView(badge)
            badges[badge] = true
        }
        if (badge.getTag(iconKey) != icon) {
            val attr = Utils.getResId(icon, "attr")
            val value = TypedValue()
            if (attr == 0 || !bubble.context.theme.resolveAttribute(attr, value, true) || value.resourceId == 0) {
                badge.visibility = View.GONE
                return
            }
            badge.setImageResource(value.resourceId)
            badge.setTag(iconKey, icon)
        }
        badge.visibility = View.VISIBLE
    }

    /** A circle in the call's dark panel color, in the bubble's bottom corner, with the icon at the call list's size. */
    private fun makeBadge(context: Context): ImageView {
        val size = ThemeUi.dp(context, 28)
        val padding = ThemeUi.dp(context, 6)
        return ImageView(context).apply {
            tag = TAG
            setPadding(padding, padding, padding, padding)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ThemeUi.color(context, "colorBackgroundTertiary", 0xff202225.toInt()))
            }
            layoutParams = FrameLayout.LayoutParams(size, size, Gravity.BOTTOM or Gravity.END).apply {
                val inset = ThemeUi.dp(context, 4)
                setMargins(inset, inset, inset, inset)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private companion object {
        const val TAG = "fixes_call_mute_badge"
        const val MUTED = "ic_mic_muted_red_strike_interactiveNormal"
        const val DEAFENED = "ic_headset_deafened_red_strike_interactiveNormal"

        /** A view tag key must be a resource id: one of Discord's that names a view on an unrelated screen. */
        val iconKey by lazy { Utils.getResId("voice_user_list_item_mute_indicator", "id") }
    }
}
