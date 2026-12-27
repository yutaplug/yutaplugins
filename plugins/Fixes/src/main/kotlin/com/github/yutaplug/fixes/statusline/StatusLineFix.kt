package com.github.yutaplug.fixes.statusline

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.activity.Activity
import com.discord.api.activity.ActivityType
import com.discord.api.presence.ClientStatus
import com.discord.models.presence.Presence
import com.discord.utilities.presence.ActivityUtilsKt
import com.discord.utilities.presence.PresenceUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ThemeUi
import java.lang.reflect.Method

/**
 * The short status line under names (member list, DMs, friends), like newer Discord: an icon for the activity and
 * its short text (the song, the game), then " • " and the custom status, instead of either the custom status or
 * "Listening to Spotify". Every list writes that line through `PresenceUtils.setPresenceText`, so that's where it's
 * built: the custom status part is still Discord's own (with its emoji), the activity is put in front of it.
 */
internal class StatusLineFix :
    Fix(
        "ShortStatusLine",
        "Activity in status lines",
        "The line under names in the member list, DMs and friends shows an icon with the song or game, next to the " +
            "custom status, like newer Discord. Its options pick the old or new icons, or words like \"Playing\" instead.",
    ) {
    private val playing = iconOption("Playing", "playing", "someone playing a game")
    private val streaming = iconOption("Streaming", "streaming", "someone streaming")
    private val listening = iconOption("Listening to", "listening", "someone listening to music")
    private val watching = iconOption("Watching", "watching", "someone watching something")
    private val competing = iconOption("Competing in", "competing", "someone competing")

    private fun iconOption(words: String, key: String, who: String) = FixOption(
        "statusLineIcon_$key",
        "${words.substringBefore(' ')} icon",
        "An icon for $who, bots too. When off, the line says \"$words ...\" instead.",
        true,
    )

    override val fixOptions get() = listOf(playing, streaming, listening, watching, competing)

    private val styleChoice = FixChoice(
        "statusLineIconStyle",
        "Icons",
        "New is newer Discord's icons, Old is this version's own. Match Newer icons shows the new ones only while " +
            "Newer icons (or the NewIcons plugin) is on.",
        listOf("New" to STYLE_NEW, "Old" to STYLE_OLD, "Match Newer icons" to STYLE_MATCH),
        STYLE_NEW,
    )

    override val fixChoices get() = listOf(styleChoice)

    /** Whether each kind of activity (by its type's ordinal) has words instead of an icon. Read once per start. */
    private val inWords = BooleanArray(ActivityType.values().size)

    /** Whether to draw newer Discord's icons. Null until the first line needs it, when every fix has started. */
    private var newStyle: Boolean? = null

    private fun readOptions() {
        inWords[ActivityType.PLAYING.ordinal] = !isOptionOn(playing)
        inWords[ActivityType.STREAMING.ordinal] = !isOptionOn(streaming)
        inWords[ActivityType.LISTENING.ordinal] = !isOptionOn(listening)
        inWords[ActivityType.WATCHING.ordinal] = !isOptionOn(watching)
        inWords[ActivityType.COMPETING.ordinal] = !isOptionOn(competing)
        newStyle = null
    }

    private fun hasNewStyle(): Boolean = newStyle ?: when (choiceOf(styleChoice)) {
        STYLE_OLD -> false
        STYLE_MATCH -> plugin.hasNewIcons()
        else -> true
    }.also { newStyle = it }

    /** Discord's own "Playing Minecraft", "Listening to Spotify" and so on, in the app's language. */
    private val wordsFor: Method by lazy {
        PresenceUtils::class.java.getDeclaredMethod("getActivityString", Context::class.java, Activity::class.java)
            .apply { isAccessible = true }
    }

    private val statusBuilder: Method by lazy {
        PresenceUtils::class.java.getDeclaredMethod(
            "getStatusDraweeSpanStringBuilder",
            Context::class.java,
            Presence::class.java,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
            java.lang.Boolean.TYPE,
        ).apply { isAccessible = true }
    }

    /** Icons by drawable id; drawables are shared, so each span draws its own bounds and color. */
    private val icons = HashMap<String, Drawable?>()

    override fun start(context: Context) {
        readOptions()
        patcher.patch(
            PresenceUtils::class.java.getDeclaredMethod(
                "setPresenceText",
                Presence::class.java,
                java.lang.Boolean.TYPE,
                SimpleDraweeSpanTextView::class.java,
                java.lang.Boolean.TYPE,
                java.lang.Boolean.TYPE,
            ),
            PreHook { call ->
                val presence = call.args[0] as? Presence ?: return@PreHook
                // Go Live keeps Discord's own "Streaming ..." line.
                if (call.args[1] as Boolean) return@PreHook
                val view = call.args[2] as SimpleDraweeSpanTextView
                try {
                    val line = line(view, presence, call.args[3] as Boolean, call.args[4] as Boolean) ?: return@PreHook
                    view.setDraweeSpanStringBuilder(line)
                    view.visibility = if (line.isNotEmpty()) View.VISIBLE else View.GONE
                    call.result = null
                } catch (e: Throwable) {
                    logger.error("Couldn't build the status line", e)
                }
            },
        )
    }

    /** The new line, or null to leave Discord's (no activity to show). */
    private fun line(view: SimpleDraweeSpanTextView, presence: Presence, showStatus: Boolean, hideEmoji: Boolean): DraweeSpanStringBuilder? {
        val activity = PresenceUtils.INSTANCE.getPrimaryActivity(presence) ?: return null
        val text = shortText(activity) ?: return null
        val prefix = SpannableStringBuilder()
        val words = if (inWords[activity.p().ordinal]) {
            wordsFor.invoke(PresenceUtils.INSTANCE, view.context, activity) as CharSequence?
        } else {
            null
        }
        if (words != null) {
            prefix.append(words)
        } else {
            icon(view.context, activity)?.let { drawable ->
                prefix.append(" ", IconSpan(drawable, ACTIVITY_GREEN), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                prefix.append(' ')
            }
            prefix.append(text)
        }
        val custom = PresenceUtils.INSTANCE.getCustomStatusActivity(presence)?.l()
        val line = if (custom != null && custom.trim().isNotEmpty()) {
            // Discord's custom status part, with its emoji: (emoji) text.
            statusBuilder.invoke(PresenceUtils.INSTANCE, view.context, presence, false, hideEmoji, showStatus, false) as DraweeSpanStringBuilder
        } else {
            DraweeSpanStringBuilder()
        }
        if (line.isNotEmpty()) prefix.append(" • ")
        line.insert(0, prefix)
        return line
    }

    /**
     * Reads the options for [fillBarLine], also while this fix is off, and sums them up in a number: the bar's line has
     * to be written again once it's another one.
     */
    fun barLook(): Int {
        readOptions()
        var look = if (hasNewStyle()) 1 else 0
        for (words in inWords) look = look * 2 + (if (words) 1 else 0)
        return look
    }

    /**
     * Fills in your line on the Floating profile bar, where newer Discord puts only the activity's icon in front of a
     * custom status, without its name. The icons and words are the ones [barLook] read last.
     * False when there's no activity to show: the line is left as it was.
     */
    fun fillBarLine(view: SimpleDraweeSpanTextView, presence: Presence): Boolean {
        val activity = PresenceUtils.INSTANCE.getPrimaryActivity(presence) ?: return false
        val custom = PresenceUtils.INSTANCE.getCustomStatusActivity(presence)?.l()
        val hasText = custom != null && custom.trim().isNotEmpty()
        val drawable = if (hasText && !inWords[activity.p().ordinal] && shortText(activity) != null) {
            icon(view.context, activity)
        } else {
            null
        }
        val line = if (drawable == null) {
            line(view, presence, true, false) ?: return false
        } else {
            val status = statusBuilder
                .invoke(PresenceUtils.INSTANCE, view.context, presence, false, false, true, false) as DraweeSpanStringBuilder
            val start = SpannableStringBuilder()
            start.append(" ", IconSpan(drawable, ACTIVITY_GREEN), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            start.append(" • ")
            status.insert(0, start)
            status
        }
        view.setDraweeSpanStringBuilder(line)
        view.visibility = if (line.isNotEmpty()) View.VISIBLE else View.GONE
        return true
    }

    /** What newer Discord shows for each kind: the song, the game, the show. */
    private fun shortText(activity: Activity): String? {
        val details = activity.e()?.takeIf { it.trim().isNotEmpty() }
        val name = activity.h()?.takeIf { it.trim().isNotEmpty() }
        return when (activity.p()) {
            ActivityType.LISTENING, ActivityType.WATCHING, ActivityType.STREAMING -> details ?: name
            ActivityType.PLAYING, ActivityType.COMPETING -> name
            else -> null
        }
    }

    private fun icon(context: Context, activity: Activity): Drawable? {
        val type = activity.p()
        if (!hasNewStyle()) {
            return old(
                context,
                when (type) {
                    ActivityType.LISTENING -> "ic_headset_white_24dp"
                    ActivityType.WATCHING -> "ic_monitor_white_24dp"
                    ActivityType.STREAMING -> "ic_videocam_white_24dp"
                    else -> "ic_controller_24dp"
                },
            )
        }
        // A Discord activity (an app played in a call or chat, like Wordle) has the EMBEDDED flag, and newer Discord
        // gives it the Activities icon instead of the controller.
        if (type == ActivityType.PLAYING && ((activity.g() ?: 0) and EMBEDDED) != 0) {
            new("ic_activities_24dp")?.let { return it }
        }
        return when (type) {
            ActivityType.LISTENING -> new("ic_activity_listening_24dp")
            ActivityType.WATCHING, ActivityType.STREAMING ->
                new("ic_activity_watching_24dp") ?: old(context, "ic_videocam_white_24dp")
            // Newer Discord's controller, or 126.21's if it can't be loaded.
            else -> new("ic_game_24dp") ?: old(context, "ic_controller_24dp")
        }
    }

    /** One of Fixes' own drawables, loaded once. */
    private fun new(name: String): Drawable? = icons.getOrPut(name) {
        val own = resources ?: return@getOrPut null
        val id = own.getIdentifier(name, "drawable", "com.github.yutaplug.fixes")
        if (id == 0) null else ResourcesCompat.getDrawable(own, id, null)?.mutate()
    }

    /**
     * One of Discord's own drawables, loaded once. Read from its file: Newer icons puts its icons in Android's cache of
     * loaded drawables, so asking for one the usual way gives the newer icon while that's on.
     */
    private fun old(context: Context, name: String): Drawable? = icons.getOrPut(name) {
        val id = Utils.getResId(name, "drawable")
        if (id == 0) null else Drawable.createFromXml(context.resources, context.resources.getXml(id))?.mutate()
    }

    // region Preview

    /** A line of each kind as it looks with the options, in the DM list's own text. */
    override fun optionsPreview(context: Context): View? {
        val box = LinearLayout(context)
        box.orientation = LinearLayout.VERTICAL
        val pad = ThemeUi.dp(context, 8)
        box.setPadding(pad * 2, pad, pad * 2, pad)
        box.background = GradientDrawable().apply {
            cornerRadius = pad.toFloat()
            setColor(ThemeUi.color(context, "colorBackgroundSecondary", 0xFF2F3136.toInt()))
        }
        val layout = Utils.getResId("widget_channels_list_item_channel_private", "layout")
        val lineId = Utils.getResId("channels_list_item_private_desc", "id")
        for (type in SAMPLES) {
            val row = LayoutInflater.from(context).inflate(layout, box, false)
            val text = row.findViewById<SimpleDraweeSpanTextView>(lineId) ?: return null
            (text.parent as? ViewGroup)?.removeView(text)
            text.tag = type
            text.setPadding(0, pad / 2, 0, pad / 2)
            box.addView(text, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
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
        // While the fix is off, nothing else reads them.
        readOptions()
        var i = 0
        while (i < box.childCount) {
            val view = box.getChildAt(i++) as? SimpleDraweeSpanTextView ?: continue
            val type = view.tag as? ActivityType ?: continue
            try {
                val activities = ArrayList<Activity>()
                activities.add(SampleActivity.of(type))
                // One with a custom status, to show how the two go together.
                if (type == ActivityType.PLAYING) {
                    activities.add(ActivityUtilsKt.createCustomStatusActivity("Having a great day", null, System.currentTimeMillis()))
                }
                line(view, Presence(ClientStatus.ONLINE, null, activities), false, false)?.let { view.setDraweeSpanStringBuilder(it) }
                view.visibility = View.VISIBLE
            } catch (e: Throwable) {
                logger.error("Couldn't draw the status line preview", e)
            }
        }
    }

    // endregion

    override fun stop(context: Context) {
        icons.clear()
    }

    /** An icon the height of the text, centered on it, in [color]. */
    private class IconSpan(private val icon: Drawable, private val color: Int) : ReplacementSpan() {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
            size(paint)

        private fun size(paint: Paint): Int = Math.round(paint.textSize * 1.1f)

        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val size = size(paint)
            val metrics = paint.fontMetricsInt
            val center = y + (metrics.ascent + metrics.descent) / 2
            val left = x.toInt()
            icon.setBounds(left, center - size / 2, left + size, center - size / 2 + size)
            icon.setTint(color)
            icon.draw(canvas)
        }
    }

    private companion object {
        const val STYLE_NEW = "new"
        const val STYLE_OLD = "old"
        const val STYLE_MATCH = "match"

        /** The preview's lines, in the options' order. */
        val SAMPLES = arrayOf(
            ActivityType.PLAYING, ActivityType.STREAMING, ActivityType.LISTENING, ActivityType.WATCHING, ActivityType.COMPETING,
        )

        /** Every activity icon's green (music, games, video), for every app (Spotify's green, from 126.21's colors). */
        const val ACTIVITY_GREEN = 0xFF1DB954.toInt()

        /** `ActivityFlags.EMBEDDED`: the activity is an app running inside Discord (docs.discord.food). */
        const val EMBEDDED = 1 shl 8
    }
}
