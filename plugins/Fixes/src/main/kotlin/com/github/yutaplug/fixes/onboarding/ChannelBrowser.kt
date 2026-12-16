package com.github.yutaplug.fixes.onboarding

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Utils
import com.discord.api.channel.Channel
import com.discord.stores.StoreStream
import com.discord.utilities.SnowflakeUtils
import com.discord.utilities.channel.ChannelSelector
import com.discord.utilities.channel.GuildChannelIconUtilsKt
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.lytefast.flexinput.R
import java.util.Locale

/**
 * Every channel you can see in a server, by category, with a checkbox to follow each one or the whole category. The
 * rows are made a few at a time, so a server with hundreds of channels opens at once.
 */
internal class ChannelBrowser(
    private val context: Context,
    private val guildId: Long,
    private val fix: OnboardingFix,
    /** Nothing more is added once the page has closed. */
    private val isOpen: () -> Boolean,
) {
    val view = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private class ChannelRow(val channel: Channel, val row: PickRow)

    private class Section(val category: Channel?, val header: View, val follow: CheckBox?, val card: LinearLayout) {
        val rows = ArrayList<ChannelRow>()
    }

    private val sections = ArrayList<Section>()
    private val nothing = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
    }
    private var query = ""
    private var followed: Set<Long> = emptySet()
    private var hiding = false
    private val lastMessages = StoreStream.getMessagesMostRecent().mostRecentIds
    private val rulesId = StoreStream.getGuilds().getGuild(guildId)?.rulesChannelId
    private val iconColor = ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY)

    private val groups = ServerChannels.groupsOf(guildId)
    private var nextGroup = 0
    private var nextChannel = 0

    init {
        view.addView(nothing)
        readFollowed()
        addRows()
    }

    private fun addRows() {
        if (!isOpen()) return
        var left = ROWS_AT_ONCE
        while (left > 0 && nextGroup < groups.size) {
            val group = groups[nextGroup]
            val section = if (nextChannel == 0) addSection(group.category) else sections.last()
            val made = channelRow(group.channels[nextChannel])
            section.rows.add(made)
            section.card.addView(made.row.view)
            left--
            nextChannel++
            if (nextChannel == group.channels.size) {
                show(section)
                nextChannel = 0
                nextGroup++
            }
        }
        if (nextChannel > 0) show(sections.last())
        if (nextGroup < groups.size) Utils.mainThread.post { addRows() } else showNothing()
    }

    private fun addSection(category: Channel?): Section {
        val side = ThemeUi.dp(context, 12)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ThemeUi.dp(context, 40)
            setPadding(side, 0, side, 0)
        }
        header.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                text = category?.p() ?: "Uncategorized"
                textSize = 16f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val follow = if (category == null) null else addFollowButton(header, category.k())
        val card = PickRow.card(context)
        view.addView(header)
        view.addView(card)
        return Section(category, header, follow, card).also { sections.add(it) }
    }

    private fun addFollowButton(header: LinearLayout, categoryId: Long): CheckBox {
        // The channel rows' own checkbox.
        val box = PickRow(context, "", "").check
        (box.parent as ViewGroup).removeView(box)
        val button = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                fix.followed.set(guildId, categoryId, !(hiding && categoryId in followed))
                refresh()
            }
        }
        button.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        button.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Subtext).apply { text = "Follow Category" },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        header.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ThemeUi.dp(context, 40)))
        return box
    }

    private fun channelRow(channel: Channel): ChannelRow {
        val row = PickRow(context, channel.p(), subtitle(channel))
        row.description.maxLines = 1
        row.description.ellipsize = TextUtils.TruncateAt.END
        val rules = if (channel.k() == rulesId) PickRow.ownIcon(fix.resources, "ic_rules_channel", iconColor) else null
        row.icon.setImageDrawable(
            rules ?: ContextCompat.getDrawable(context, GuildChannelIconUtilsKt.guildChannelIcon(channel))
                ?.mutate()?.apply { setTint(iconColor) },
        )
        // The checkbox follows; the rest of the row opens the channel, to have a look first. Opening a voice channel
        // would join it, so its whole row follows.
        row.check.isClickable = true
        row.check.contentDescription = "Follow ${channel.p()}"
        row.check.setOnClickListener { toggle(channel) }
        row.view.setOnClickListener { if (ServerChannels.isVoice(channel)) toggle(channel) else open(channel) }
        return ChannelRow(channel, row)
    }

    private fun toggle(channel: Channel) {
        val withCategory = hiding && channel.u() in followed
        if (!withCategory) fix.followed.set(guildId, channel.k(), hiding && channel.k() !in followed)
        refresh()
    }

    private fun open(channel: Channel) {
        ChannelSelector.getInstance().findAndSet(context, channel.k())
        ChannelListParts.activityOf(context)?.finish()
    }

    // region what's shown

    fun search(text: String) {
        query = text.lowercase(Locale.ROOT)
        for (section in sections) show(section)
        showNothing()
    }

    /** Reads again what you follow. */
    fun refresh() {
        readFollowed()
        for (section in sections) show(section)
    }

    private fun readFollowed() {
        hiding = fix.followed.hidesOthers(guildId)
        followed = fix.followed.followedIn(guildId)
    }

    private fun matches(channel: Channel) = channel.p().lowercase(Locale.ROOT).contains(query)

    private fun show(section: Section) {
        val category = section.category
        val wholeCategory = hiding && category != null && category.k() in followed
        section.follow?.isChecked = wholeCategory
        // A category that matches the search shows all its channels.
        val all = query.isEmpty() || (category != null && matches(category))
        val alpha = if (wholeCategory) DIMMED else 1f
        var last: PickRow? = null
        for (item in section.rows) {
            val row = item.row
            row.check.isChecked = !hiding || wholeCategory || item.channel.k() in followed
            row.check.isEnabled = !wholeCategory
            row.icon.alpha = alpha
            row.title.alpha = alpha
            row.description.alpha = alpha
            row.check.alpha = alpha
            val shown = all || matches(item.channel)
            row.view.visibility = if (shown) View.VISIBLE else View.GONE
            if (!shown) continue
            last?.lineShown = true
            row.lineShown = false
            last = row
        }
        val visibility = if (last == null) View.GONE else View.VISIBLE
        section.header.visibility = visibility
        section.card.visibility = visibility
    }

    private fun showNothing() {
        val empty = nextGroup >= groups.size && sections.none { it.card.visibility == View.VISIBLE }
        nothing.text = if (query.isEmpty()) "There are no channels here." else "No channels match your search."
        nothing.visibility = if (empty) View.VISIBLE else View.GONE
    }

    /** The channel's topic, or when it was last used. */
    private fun subtitle(channel: Channel): String {
        val topic = channel.C()?.trim() ?: ""
        if (topic.isNotEmpty()) return topic.replace('\n', ' ')
        if (ServerChannels.isVoice(channel)) return ""
        val last = Math.max(lastMessages[channel.k()] ?: 0L, channel.l())
        if (last == 0L) return ""
        val sentAt = (last ushr 22) + SnowflakeUtils.DISCORD_EPOCH
        val minutes = (System.currentTimeMillis() - sentAt) / 60_000L
        val hours = minutes / 60
        val days = hours / 24
        return when {
            minutes < 1 -> "Active just now"
            hours < 1 -> active(minutes, "minute")
            days < 1 -> active(hours, "hour")
            days < 30 -> active(days, "day")
            days < 365 -> active(days / 30, "month")
            else -> active(days / 365, "year")
        }
    }

    private fun active(count: Long, unit: String) = "Active $count $unit${if (count == 1L) "" else "s"} ago"

    // endregion

    private companion object {
        const val ROWS_AT_ONCE = 20
        const val DIMMED = 0.5f
    }
}
