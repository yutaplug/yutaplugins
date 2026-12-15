package com.github.yutaplug.fixes.membersince

import android.content.Context
import android.graphics.PorterDuff
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.utilities.guilds.GuildUtilsKt
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.text.DateFormat

/**
 * Newer Discord's "Member since" section in profiles: the Discord logo with the day the account was made (from its
 * id), and in a server, the server's icon with the day they joined it (the member's `joined_at`). With the "Last
 * message" option, a line under them says when they last wrote in this server or DM, from Discord's message search.
 * Tapping the section switches its times between dates and how long ago ("3 years ago"), saved for every profile.
 *
 * The section is a copy of the profile's own section layout (`widget_user_rich_presence`: a section header and a
 * card, its text views reused), placed after About Me once per sheet and filled on each `configureUI`.
 */
internal class MemberSinceFix :
    Fix(
        "UserDetails",
        "Member since",
        "Shows when someone made their account and when they joined the server, in a Member Since section of " +
            "their profile. Tap it to switch between dates and how long ago.",
    ) {
    override val alsoReplaces get() = listOf("BetterUserDetails")

    private val lastMessage = FixOption(
        "memberSinceLastMessage",
        "Last message",
        "Also shows when they last sent a message in this server or DM, found with Discord's search.",
        false,
    )

    private val dayCount = FixOption(
        "memberSinceDays",
        "Number of days",
        "Also shows how many days ago each date was, like \"Sep 22, 2020 (2,265 days)\". When the section shows " +
            "how long ago instead (tap it), it counts in days too: \"2,265 days ago\".",
        false,
    )

    override val fixOptions get() = listOf(lastMessage, dayCount)

    /** Shown again from the saved settings on the next update, so the sections aren't remade. */
    override fun onOptionChanged(option: com.github.yutaplug.fixes.FixOption) {
        if (option === dayCount) {
            for (ref in made) ((ref.get()?.tag) as? Section)?.let { render(it) }
        } else {
            super.onOptionChanged(option)
        }
    }

    /** The sections made, to take them out again when the fix stops. Weak: closed sheets mustn't stay. */
    private val made = ArrayList<WeakReference<View>>()

    /** Last message times by search (where + who): millis, or [NONE]. */
    private val found = object : LinkedHashMap<String, Found>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Found>?) = size > MAX_FOUND
    }
    private val searching = HashSet<String>()

    private class Found(val at: Long, val checked: Long)

    private var dayFormat: DateFormat? = null
    private var timeFormat: DateFormat? = null

    override fun start(context: Context) {
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                val state = call.args[0] as? WidgetUserSheetViewModel.ViewState.Loaded ?: return@Hook
                val root = (call.thisObject as Fragment).view ?: return@Hook
                try {
                    show(root, state)
                } catch (e: Throwable) {
                    logger.error("Couldn't show Member Since", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (ref in made) {
            val view = ref.get() ?: continue
            (view.parent as? ViewGroup)?.removeView(view)
        }
        made.clear()
        found.clear()
        searching.clear()
        dayFormat = null
        timeFormat = null
    }

    /** The section's views, kept as its root's tag, and the times it shows (so a tap can show them the other way). */
    private class Section(
        val card: androidx.cardview.widget.CardView?,
        val created: TextView,
        val guildIcon: FrameLayout,
        val joined: TextView,
        val last: TextView,
    ) {
        /** The search the last message line shows, so a late answer for another profile isn't put in. */
        var search: String? = null
        var createdAt = 0L

        /** 0 outside a server. */
        var joinedAt = 0L

        /** Their last message's time or [NONE], null while it isn't known (the line then has its own text). */
        var lastAt: Long? = null
    }

    /** Whether times show as "3 years ago" instead of a date; tapping the section switches it. */
    private val relative get() = settings.getBool(RELATIVE_KEY, false)

    /** Writes the section's times in the chosen form. */
    private fun render(section: Section) {
        val inServer = section.joinedAt > 0
        section.created.text = moment(section.createdAt, false) + if (inServer) "  •" else ""
        if (inServer) section.joined.text = moment(section.joinedAt, false)
        section.lastAt?.let { section.last.text = lastText(it) }
    }

    /** A day ([withTime] false) or a day and time, or how long ago it was; in days too with "Number of days". */
    private fun moment(millis: Long, withTime: Boolean): String {
        val days = isOptionOn(dayCount)
        if (relative) return if (days && !withTime) daysAgo(millis) + " ago" else ago(millis)
        val date = if (withTime) time(millis) else day(millis)
        return if (days && !withTime) "$date (${daysAgo(millis)})" else date
    }

    /** "2,265 days", "1 day", "0 days": whole days since [millis]. */
    private fun daysAgo(millis: Long): String {
        val days = Math.max(0L, (System.currentTimeMillis() - millis) / 86_400_000L)
        val format = countFormat ?: java.text.NumberFormat.getIntegerInstance().also { countFormat = it }
        return format.format(days) + if (days == 1L) " day" else " days"
    }

    private var countFormat: java.text.NumberFormat? = null

    /** "3 years ago", "5 months ago", "12 days ago"… the biggest whole unit. */
    private fun ago(millis: Long): String {
        val seconds = Math.max(0L, (System.currentTimeMillis() - millis) / 1000)
        val (count, unit) = when {
            seconds >= YEAR_S -> seconds / YEAR_S to "year"
            seconds >= MONTH_S -> seconds / MONTH_S to "month"
            seconds >= 86_400 -> seconds / 86_400 to "day"
            seconds >= 3_600 -> seconds / 3_600 to "hour"
            seconds >= 60 -> seconds / 60 to "minute"
            else -> return "just now"
        }
        return "$count $unit${if (count == 1L) "" else "s"} ago"
    }

    private fun show(root: View, state: WidgetUserSheetViewModel.ViewState.Loaded) {
        val content = root.findViewById<LinearLayout>(Utils.getResId("user_sheet_content", "id")) ?: return
        val section = sectionIn(content) ?: build(content) ?: return
        matchAboutMe(content, section)
        val user = state.user

        val joinedAt = state.guildMember?.joinedAt?.g() ?: 0L
        val inServer = joinedAt > 0
        section.createdAt = snowflakeTime(user.id)
        section.joinedAt = if (inServer) joinedAt else 0L
        section.guildIcon.visibility = if (inServer) View.VISIBLE else View.GONE
        section.joined.visibility = if (inServer) View.VISIBLE else View.GONE
        if (inServer) showGuildIcon(section.guildIcon, state.guildIconURL, state.guildName)

        val search = if (isOptionOn(lastMessage)) searchFor(state) else null
        section.search = search
        section.lastAt = null
        render(section)
        if (search == null) {
            section.last.visibility = View.GONE
            return
        }
        section.last.visibility = View.VISIBLE
        val known = found[search]
        if (known != null && System.currentTimeMillis() - known.checked < FRESH_MS) {
            section.lastAt = known.at
            render(section)
            return
        }
        section.last.text = "Last message: looking…"
        if (searching.add(search)) {
            val target = WeakReference(section)
            Utils.threadPool.execute { lookUp(search, target) }
        }
    }

    /**
     * The card in About Me's color. Profile effects paints the sheet's cards in the profile's colors on each update,
     * but when its hook ran before this one, the section was made after the painting and stayed in Discord's dark
     * color (which hook runs first depends on the order the fixes were turned on, so it only happened to some).
     */
    private fun matchAboutMe(content: ViewGroup, section: Section) {
        val card = section.card ?: return
        val about = content.findViewById<View>(Utils.getResId("about_me_card", "id")) as? androidx.cardview.widget.CardView ?: return
        val color = about.cardBackgroundColor
        if (card.cardBackgroundColor.defaultColor == color.defaultColor) return
        card.setCardBackgroundColor(color)
        card.cardElevation = about.cardElevation
    }

    /** The section already in this sheet, if any. */
    private fun sectionIn(content: ViewGroup): Section? {
        var i = 0
        while (i < content.childCount) {
            (content.getChildAt(i).tag as? Section)?.let { return it }
            i++
        }
        return null
    }

    private fun build(content: LinearLayout): Section? {
        val ctx = content.context
        val layout = Utils.getResId("widget_user_rich_presence", "layout")
        if (layout == 0) return null
        val root = LayoutInflater.from(ctx).inflate(layout, content, false) as? LinearLayout ?: return null
        val header = root.findViewById<TextView>(Utils.getResId("rich_presence_header", "id")) ?: return null
        val title = root.findViewById<TextView>(Utils.getResId("rich_presence_title", "id")) ?: return null
        val details = root.findViewById<TextView>(Utils.getResId("rich_presence_details", "id")) ?: return null
        val state = root.findViewById<TextView>(Utils.getResId("rich_presence_state", "id")) ?: return null
        val time = root.findViewById<TextView>(Utils.getResId("rich_presence_time", "id")) ?: return null
        header.text = "Member since"

        // The card's own body has the activity's layout; its padding is kept, its contents are replaced.
        val parent = header.parent as? ViewGroup ?: return null
        val card = parent.getChildAt(parent.indexOfChild(header) + 1) as? ViewGroup ?: return null
        val body = card.getChildAt(0) ?: return null
        card.removeView(body)
        for (view in listOf(details, state, time)) (view.parent as? ViewGroup)?.removeView(view)

        val primary = title.textColors
        details.setTextColor(primary)
        state.setTextColor(primary)
        // Two lines at most: with the number of days, two dates can be too long for one.
        details.maxLines = 2
        state.maxLines = 2
        details.ellipsize = android.text.TextUtils.TruncateAt.END
        state.ellipsize = android.text.TextUtils.TruncateAt.END

        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            // Tighter than an activity's card: two short lines don't need its room.
            setPadding(
                body.paddingLeft * 2 / 3,
                body.paddingTop * 2 / 3,
                body.paddingRight * 2 / 3,
                body.paddingBottom * 2 / 3,
            )
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconSize = dp(ctx, 16)
        val logo = ImageView(ctx).apply {
            discordLogo(ctx)?.mutate()?.let {
                // Dimmer than the dates, like newer Discord: the dates' color is white in the dark themes.
                it.setColorFilter(ThemeUi.color(ctx, "colorTextMuted", primary.defaultColor), PorterDuff.Mode.SRC_IN)
                setImageDrawable(it)
            }
        }
        row.addView(logo, LinearLayout.LayoutParams(iconSize, iconSize).apply { marginEnd = dp(ctx, 6) })
        row.addView(details, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val guildIcon = FrameLayout(ctx)
        LayoutInflater.from(ctx).inflate(Utils.getResId("view_guild", "layout"), guildIcon, true)
        row.addView(
            guildIcon,
            LinearLayout.LayoutParams(iconSize, iconSize).apply {
                marginStart = dp(ctx, 10)
                marginEnd = dp(ctx, 6)
            },
        )
        row.addView(state, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(row)
        box.addView(
            time,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(ctx, 4)
            },
        )
        card.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // After About Me, like newer Discord.
        val about = content.findViewById<View>(Utils.getResId("about_me_card", "id"))
        val at = if (about != null && about.parent === content) content.indexOfChild(about) + 1 else content.childCount
        content.addView(root, at)

        val section = Section(card as? androidx.cardview.widget.CardView, details, guildIcon, state, time)
        root.tag = section
        // Tapping the card switches every time in it between dates and how long ago (saved, for every profile).
        card.setOnClickListener {
            settings.setBool(RELATIVE_KEY, !relative)
            render(section)
        }
        made.removeAll { it.get() == null }
        made.add(WeakReference(root))
        return section
    }

    /**
     * Discord's current logo, the one on the app's own Home tab (`ic_tab_home`), shipped with Fixes: 126.21 only has it
     * as a vector on Android 7+, and its `img_logo_square` is an older, rounder logo that didn't match.
     */
    private fun discordLogo(ctx: Context): android.graphics.drawable.Drawable? {
        val own = resources
        val id = own?.getIdentifier("ic_member_since_discord_24dp", "drawable", "com.github.yutaplug.fixes") ?: 0
        if (own != null && id != 0) return androidx.core.content.res.ResourcesCompat.getDrawable(own, id, null)
        return ContextCompat.getDrawable(ctx, Utils.getResId("img_logo_square", "drawable"))
    }

    /** The server's icon, or its short name on Discord's placeholder when it has none (like Discord's own). */
    private fun showGuildIcon(frame: FrameLayout, url: String?, name: String?) {
        val image = frame.findViewById<SimpleDraweeView>(Utils.getResId("guild_avatar", "id")) ?: return
        val text = frame.findViewById<TextView>(Utils.getResId("guild_text", "id"))
        if (url != null && url.isNotEmpty()) {
            image.setImageURI(url)
            text?.text = ""
        } else {
            image.setImageURI(null as String?)
            text?.text = name?.let { GuildUtilsKt.computeShortName(it) } ?: ""
        }
    }

    /** Where to look for their last message: the server the sheet was opened in, or its DM. */
    private fun searchFor(state: WidgetUserSheetViewModel.ViewState.Loaded): String? {
        val who = state.user.id
        val guild = state.guildId
        if (guild != null && guild > 0) return "/guilds/$guild/messages/search?author_id=$who"
        val channel = state.channel ?: return null
        // DMs and group DMs.
        if (channel.D() == 1 || channel.D() == 3) return "/channels/${channel.k()}/messages/search?author_id=$who"
        return null
    }

    private fun lookUp(search: String, target: WeakReference<Section>) {
        val at = try {
            newestMessage(search)
        } catch (e: Throwable) {
            logger.warn("Couldn't find the last message: ${e.message}")
            null
        }
        Utils.mainThread.post {
            searching.remove(search)
            if (at != null) found[search] = Found(at, System.currentTimeMillis())
            val section = target.get() ?: return@post
            if (section.search != search) return@post
            section.lastAt = at
            if (at != null) render(section) else section.last.text = "Last message: couldn't load"
        }
    }

    /** Their newest message's time, or [NONE]. Search answers 202 while it indexes, so that's waited out a few times. */
    private fun newestMessage(search: String): Long {
        var tries = 0
        while (true) {
            val json = Http.Request.newDiscordRNRequest("$search&sort_by=timestamp&sort_order=desc&limit=1&include_nsfw=true", "GET")
                .use { request ->
                    request.setRequestTimeout(15_000)
                    val response = request.execute()
                    if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
                    JSONObject(response.text())
                }
            val messages = json.optJSONArray("messages")
            if (messages != null) {
                val first = messages.optJSONArray(0)?.optJSONObject(0) ?: return NONE
                return snowflakeTime(first.getString("id").toLong())
            }
            if (++tries >= 3) throw IllegalStateException("search isn't ready")
            val wait = (json.optDouble("retry_after", 2.0) * 1000).toLong()
            Thread.sleep(Math.max(1000L, Math.min(wait, 5000L)))
        }
    }

    private fun lastText(at: Long) = if (at == NONE) "Last message: none found" else "Last message: ${moment(at, true)}"

    private fun day(millis: Long): String {
        val format = dayFormat ?: DateFormat.getDateInstance(DateFormat.MEDIUM).also { dayFormat = it }
        return format.format(millis)
    }

    private fun time(millis: Long): String {
        val format = timeFormat ?: DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).also { timeFormat = it }
        return format.format(millis)
    }

    private fun dp(ctx: Context, value: Int) = (value * ctx.resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        /** No message found. */
        const val NONE = -1L

        /** Discord's epoch: the first second of 2015, where snowflake times start. */
        const val DISCORD_EPOCH = 1420070400000L

        const val RELATIVE_KEY = "memberSinceRelative"
        const val YEAR_S = 365L * 86_400
        const val MONTH_S = 30L * 86_400

        const val MAX_FOUND = 100

        /** How long a found last message is shown before it's looked up again. */
        const val FRESH_MS = 5 * 60_000L

        fun snowflakeTime(id: Long) = (id ushr 22) + DISCORD_EPOCH
    }
}
