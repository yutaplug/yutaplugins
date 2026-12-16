package com.github.yutaplug.fixes.dmheader

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.databinding.WidgetHomeBinding
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.presence.PresenceUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * The chat header of a DM or group DM, like newer Discord: the picture the DM list shows (the person's avatar, or the
 * group's icon) in place of the @ or group icon, and in a DM, the line the DM list shows under the name (their custom
 * status, else their activity) under the name. Both are copies of the DM list row's own views, set from the header's
 * `configure`, which Discord runs once per change of the chat's model (another channel, a new presence).
 *
 * The header's own icon stays in place, empty and the avatar's size, so the title keeps its spot in the layout; the
 * subtitle is kept as well, invisible, holding the line's space under the title, with the copy drawn over it.
 */
internal class DmHeaderFix :
    Fix(
        "ProfileInHeader",
        "DM header profile",
        "Shows the person's avatar or the group's icon in a DM's header, and their custom status or activity under " +
            "their name, like newer Discord.",
    ) {
    override val alsoReplaces get() = listOf("AvatarInHeader")

    /** Headers changed, to put back when the fix stops. Weak keys; values never reach them. */
    private val headers = WeakHashMap<ViewGroup, Boolean>()

    private val iconId by lazy { Utils.getResId("toolbar_icon", "id") }
    private val subtitleId by lazy { Utils.getResId("toolbar_title_subtext", "id") }
    private val avatarSize by lazy { Utils.getResId("avatar_size_standard", "dimen") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetHomeHeaderManager::class.java.getDeclaredMethod(
                "configure",
                WidgetHome::class.java,
                WidgetHomeModel::class.java,
                WidgetHomeBinding::class.java,
            ),
            Hook { call ->
                try {
                    val home = call.args[0] as WidgetHome
                    val header = home.actionBarTitleLayout ?: return@Hook
                    dress(header, call.args[1] as WidgetHomeModel)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the profile in the header", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (header in ArrayList(headers.keys)) {
            header.findViewWithTag<View>(AVATAR)?.let { header.removeView(it) }
            header.findViewWithTag<View>(STATUS)?.let { header.removeView(it) }
            val icon = header.findViewById<ImageView>(iconId)
            (icon?.getTag(savedKey) as? Drawable)?.let { icon.setImageDrawable(it) }
            icon?.setTag(savedKey, null)
            header.findViewById<View>(subtitleId)?.let { if (it.visibility == View.INVISIBLE) it.visibility = View.GONE }
        }
        headers.clear()
    }

    private fun dress(header: ViewGroup, model: WidgetHomeModel) {
        val channel = model.channel
        val type = channel?.D()
        val icon = header.findViewById<ImageView>(iconId) ?: return
        val subtitle = header.findViewById<TextView>(subtitleId) ?: return
        if (channel == null || (type != DM && type != GROUP_DM)) {
            // Discord has just set its own icon and subtitle here.
            header.findViewWithTag<View>(AVATAR)?.visibility = View.GONE
            header.findViewWithTag<View>(STATUS)?.visibility = View.GONE
            return
        }
        val parts = parts(header) ?: return
        val (avatar, status) = parts
        headers[header] = true

        // The header's icon keeps its place, empty, at the avatar's size; Discord's drawable is kept for stop.
        icon.setTag(savedKey, icon.drawable)
        val side = ThemeUi.dp(header.context, SIZE_DP)
        icon.setImageDrawable(GradientDrawable().apply { setSize(side, side) })
        icon.visibility = View.VISIBLE
        avatar.visibility = View.VISIBLE
        IconUtils.setIcon(avatar, channel, avatarSize)

        if (type != DM) {
            status.visibility = View.GONE
            return
        }
        PresenceUtils.setPresenceText(model.dmPresence, false, status, false, false)
        if (status.visibility == View.VISIBLE) {
            // Holds the line's space under the title, which Discord's layout centers with it.
            subtitle.text = status.text
            subtitle.visibility = View.INVISIBLE
        }
    }

    /** The avatar and status line copied from the DM list row, added to [header] once. */
    private fun parts(header: ViewGroup): Pair<SimpleDraweeView, SimpleDraweeSpanTextView>? {
        val made = header.findViewWithTag<SimpleDraweeView>(AVATAR)
        if (made != null) return made to (header.findViewWithTag<SimpleDraweeSpanTextView>(STATUS) ?: return null)
        val context = header.context
        val row = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_channels_list_item_channel_private", "layout"), header, false)
        val avatar = row.findViewById<SimpleDraweeView>(Utils.getResId("channels_list_item_private_avatar", "id"))
            ?: return null
        val status = row.findViewById<SimpleDraweeSpanTextView>(Utils.getResId("channels_list_item_private_desc", "id"))
            ?: return null
        (avatar.parent as? ViewGroup)?.removeView(avatar)
        (status.parent as? ViewGroup)?.removeView(status)

        val side = ThemeUi.dp(context, SIZE_DP)
        avatar.tag = AVATAR
        avatar.id = View.generateViewId()
        header.addView(
            avatar,
            ConstraintLayout.LayoutParams(side, side).apply {
                startToStart = iconId
                endToEnd = iconId
                topToTop = iconId
                bottomToBottom = iconId
            },
        )

        // The header's own subtitle look, on the row's text view (which can draw custom emojis).
        val subtitle = header.findViewById<TextView>(subtitleId)
        status.tag = STATUS
        status.id = View.generateViewId()
        if (subtitle != null) {
            status.setTextSize(TypedValue.COMPLEX_UNIT_PX, subtitle.textSize)
            status.typeface = subtitle.typeface
            status.setTextColor(subtitle.textColors)
        }
        status.maxLines = 1
        status.ellipsize = TextUtils.TruncateAt.END
        status.setPadding(0, 0, 0, 0)
        header.addView(
            status,
            ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                startToStart = subtitleId
                topToTop = subtitleId
                bottomToBottom = subtitleId
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
                horizontalBias = 0f
                constrainedWidth = true
            },
        )
        return avatar to status
    }

    companion object {
        private const val DM = 1
        private const val GROUP_DM = 3
        private const val SIZE_DP = 24

        /** The tags of the picture and status line, for Hide top bar items. */
        const val AVATAR = "fixes_dm_header_avatar"
        const val STATUS = "fixes_dm_header_status"

        /** A view tag key must be a resource id: one of Discord's that names a view on an unrelated screen. */
        private val savedKey by lazy { Utils.getResId("channels_list_item_private_mentions", "id") }
    }
}
