package com.github.yutaplug.fixes.dmheader

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.activity.Activity
import com.discord.api.activity.ActivityEmoji
import com.discord.api.activity.ActivityType
import com.discord.api.channel.Channel
import com.discord.api.channel.ChannelUtils
import com.discord.api.presence.ClientStatus
import com.discord.databinding.WidgetHomeBinding
import com.discord.models.presence.Presence
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserPresence
import com.discord.utilities.channel.GuildChannelIconUtilsKt
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.presence.ActivityUtilsKt
import com.discord.utilities.presence.PresenceUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.views.ToolbarTitleLayout
import com.discord.widgets.home.WidgetHome
import com.discord.widgets.home.WidgetHomeHeaderManager
import com.discord.widgets.home.WidgetHomeModel
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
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
            "their name, like newer Discord. Its options pick which, with a preview, and can show the server's icon in channels.",
    ) {
    override val alsoReplaces get() = listOf("AvatarInHeader")

    private val dmAvatar = FixOption("dmHeaderAvatar", "Avatar in DMs", "The person's avatar in place of the @ in a DM's header.", true)

    private val groupIcon = FixOption("dmHeaderGroupIcon", "Group icon", "The group's icon in a group DM's header.", true)

    private val statusLine = FixOption(
        "dmHeaderStatus",
        "Status under the name",
        "Their custom status or activity under their name in a DM's header.",
        true,
    )

    private val serverIcon = FixOption(
        "dmHeaderServerIcon",
        "Server icon in channels",
        "The server's icon in place of the channel icon in a server channel's header.",
        false,
    )

    override val fixOptions get() = listOf(dmAvatar, groupIcon, statusLine, serverIcon)

    // Only for the preview: the status its DM shows, so each kind of line can be seen without someone having it.
    private val previewStatus = FixChoice(
        "dmHeaderPreviewStatus",
        "Status in the preview",
        "What the DM in the preview above shows under the name.",
        listOf(
            "Their real status" to REAL,
            "Custom status" to "custom",
            "Playing" to "playing",
            "Streaming" to "streaming",
            "Listening" to "listening",
            "Watching" to "watching",
            "Competing" to "competing",
        ),
        "custom",
    )

    override val fixChoices get() = listOf(previewStatus)

    // The choice only changes the preview, which the options page redraws.
    override fun onChoiceChanged(choice: FixChoice) {}

    // Read each time the header is set; the chat's header changes with the next channel.
    override fun onOptionChanged(option: FixOption) {}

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
                    val model = call.args[1] as WidgetHomeModel
                    dress(header, model.channel, model.dmPresence)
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

    private fun dress(header: ViewGroup, channel: Channel?, presence: Presence?) {
        val type = channel?.D()
        val icon = header.findViewById<ImageView>(iconId) ?: return
        val subtitle = header.findViewById<TextView>(subtitleId) ?: return
        val guild = if (channel != null && type != DM && type != GROUP_DM && channel.i() != 0L) {
            StoreStream.getGuilds().getGuild(channel.i())
        } else {
            null
        }
        val picture = when {
            channel == null -> false
            type == DM -> isOptionOn(dmAvatar)
            type == GROUP_DM -> isOptionOn(groupIcon)
            else -> guild != null && isOptionOn(serverIcon)
        }
        val line = type == DM && isOptionOn(statusLine)
        if (!picture && !line) {
            // Discord has just set its own icon and subtitle here.
            header.findViewWithTag<View>(AVATAR)?.visibility = View.GONE
            header.findViewWithTag<View>(STATUS)?.visibility = View.GONE
            return
        }
        val parts = parts(header) ?: return
        val (avatar, status) = parts
        headers[header] = true

        if (picture) {
            // The header's icon keeps its place, empty, at the avatar's size; Discord's drawable is kept for stop.
            icon.setTag(savedKey, icon.drawable)
            val side = ThemeUi.dp(header.context, SIZE_DP)
            icon.setImageDrawable(GradientDrawable().apply { setSize(side, side) })
            icon.visibility = View.VISIBLE
            avatar.visibility = View.VISIBLE
            if (guild != null) IconUtils.setIcon(avatar, guild, avatarSize) else IconUtils.setIcon(avatar, channel, avatarSize)
        } else {
            avatar.visibility = View.GONE
        }

        if (!line) {
            status.visibility = View.GONE
            return
        }
        PresenceUtils.setPresenceText(presence, false, status, false, false)
        if (status.visibility == View.VISIBLE) {
            // Holds the line's space under the title, which Discord's layout centers with it.
            subtitle.text = status.text
            subtitle.visibility = View.INVISIBLE
        }
    }

    // region Preview

    /**
     * The header as it looks with the options, for your latest DM, your latest group DM and a channel of the server
     * you're in (or your first one), each in Discord's own header layout. Those it can't find are left out.
     */
    override fun optionsPreview(context: Context): View? {
        val samples = samples(context)
        if (samples.isEmpty()) return null
        val box = LinearLayout(context)
        box.orientation = LinearLayout.VERTICAL
        val pad = ThemeUi.dp(context, 8)
        box.setPadding(pad * 2, pad, pad * 2, pad)
        box.background = GradientDrawable().apply {
            cornerRadius = pad.toFloat()
            setColor(ThemeUi.color(context, "colorBackgroundSecondary", 0xFF2F3136.toInt()))
        }
        for (sample in samples) {
            val bar = ToolbarTitleLayout(context)
            bar.setTag(sampleKey, sample)
            box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 52)))
        }
        val outer = FrameLayout(context)
        outer.addView(
            box,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(pad * 2, pad * 2, pad * 2, pad)
            },
        )
        refreshOptionsPreview(outer)
        return outer
    }

    override fun refreshOptionsPreview(preview: View) {
        val box = (preview as? ViewGroup)?.getChildAt(0) as? ViewGroup ?: return
        var i = 0
        while (i < box.childCount) {
            val bar = box.getChildAt(i++) as? ToolbarTitleLayout ?: continue
            val sample = bar.getTag(sampleKey) as? Sample ?: continue
            try {
                // What Discord's header shows, then this fix's changes, as on each configure.
                bar.a(sample.title, sample.icon, null)
                bar.setSubtitle(null)
                val presence = if (sample.channel.D() == DM) previewPresence(sample.presence) else sample.presence
                dress(bar, sample.channel, presence)
            } catch (e: Throwable) {
                logger.error("Couldn't draw the header preview", e)
            }
        }
    }

    private class Sample(val channel: Channel, val title: CharSequence, val icon: Int?, val presence: Presence?)

    private fun samples(context: Context): List<Sample> {
        val list = ArrayList<Sample>()
        val channels = StoreStream.getChannels()
        val privates = channels.getChannelsForGuild(0L).values
        latest(privates, DM)?.let { dm ->
            val user = ChannelUtils.a(dm)
            val presence = user?.let { presenceOf(it.id) }
            list.add(Sample(dm, ChannelUtils.d(dm, context, false), drawable("ic_direct_message_header"), presence))
        }
        latest(privates, GROUP_DM)?.let { group ->
            list.add(Sample(group, ChannelUtils.d(group, context, false), drawable("ic_group_message_header"), null))
        }
        var guildId = StoreStream.getGuildSelected().selectedGuildId
        if (guildId == 0L) guildId = StoreStream.getGuilds().getGuilds().keys.firstOrNull() ?: 0L
        if (guildId != 0L) {
            var first: Channel? = null
            for (channel in channels.getChannelsForGuild(guildId).values) {
                if (channel.D() == TEXT && (first == null || channel.w() < first.w())) first = channel
            }
            first?.let {
                list.add(Sample(it, ChannelUtils.d(it, context, false), GuildChannelIconUtilsKt.guildChannelIcon(it), null))
            }
        }
        return list
    }

    /**
     * [userId]'s presence. StoreUserPresence has two getPresences, differing only in what they return (Kotlin can't
     * tell them apart), so the one giving a Map is called by reflection.
     */
    private fun presenceOf(userId: Long): Presence? = try {
        (presencesGetter?.invoke(StoreStream.getPresences()) as? Map<*, *>)?.get(userId) as? Presence
    } catch (e: Throwable) {
        null
    }

    private val presencesGetter by lazy {
        StoreUserPresence::class.java.methods.firstOrNull { it.name == "getPresences" && it.returnType == Map::class.java }
    }

    /** The DM sample's presence with the status picked in [previewStatus], made up the way the API sends it. */
    private fun previewPresence(real: Presence?): Presence? {
        val now = System.currentTimeMillis()
        val activity = when (choiceOf(previewStatus)) {
            "custom" -> ActivityUtilsKt.createCustomStatusActivity("Having a great day", ActivityEmoji(null, "\u2728", false), now)
            "playing" -> activity("Minecraft", ActivityType.PLAYING, null)
            "streaming" -> activity("Twitch", ActivityType.STREAMING, "Building a castle")
            "listening" -> activity("Spotify", ActivityType.LISTENING, null)
            "watching" -> activity("YouTube", ActivityType.WATCHING, null)
            "competing" -> activity("Rocket League", ActivityType.COMPETING, null)
            else -> return real
        }
        return Presence(ClientStatus.ONLINE, null, listOf(activity))
    }

    private fun activity(name: String, type: ActivityType, details: String?) = Activity(
        name, type, null, System.currentTimeMillis(), null, null, details, null, null, null, null, null, null, null, null,
        null, null, null,
    )

    /** The channel of [type] with the newest message. */
    private fun latest(channels: Collection<Channel>, type: Int): Channel? {
        var best: Channel? = null
        for (channel in channels) {
            if (channel.D() == type && (best == null || channel.l() > best.l())) best = channel
        }
        return best
    }

    private fun drawable(name: String): Int? = Utils.getResId(name, "drawable").takeIf { it != 0 }

    // endregion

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
        private const val TEXT = 0
        private const val REAL = "real"
        private const val SIZE_DP = 24

        /** The tags of the picture and status line, for Hide top bar items. */
        const val AVATAR = "fixes_dm_header_avatar"
        const val STATUS = "fixes_dm_header_status"

        /** A view tag key must be a resource id: one of Discord's that names a view on an unrelated screen. */
        private val savedKey by lazy { Utils.getResId("channels_list_item_private_mentions", "id") }

        /** The preview header's sample, kept on it. */
        private val sampleKey by lazy { Utils.getResId("channels_list_item_private_name", "id") }
    }
}
