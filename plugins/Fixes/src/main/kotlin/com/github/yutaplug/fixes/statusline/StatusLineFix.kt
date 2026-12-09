package com.github.yutaplug.fixes.statusline

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.discord.api.activity.Activity
import com.discord.api.activity.ActivityType
import com.discord.models.presence.Presence
import com.discord.utilities.presence.PresenceUtils
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.facebook.drawee.span.DraweeSpanStringBuilder
import com.github.yutaplug.fixes.Fix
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
            "custom status, like newer Discord.",
    ) {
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
        icon(view.context, activity)?.let { drawable ->
            prefix.append(" ", IconSpan(drawable, ACTIVITY_GREEN), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            prefix.append(' ')
        }
        prefix.append(text)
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
        // A Discord activity (an app played in a call or chat, like Wordle) has the EMBEDDED flag, and newer Discord
        // gives it the Activities icon instead of the controller.
        if (activity.p() == ActivityType.PLAYING && ((activity.g() ?: 0) and EMBEDDED) != 0) {
            drawable(context, "ic_activities_24dp", own = true)?.let { return it }
        }
        return when (activity.p()) {
            ActivityType.LISTENING -> drawable(context, "ic_activity_listening_24dp", own = true)
            ActivityType.WATCHING, ActivityType.STREAMING ->
                drawable(context, "ic_activity_watching_24dp", own = true) ?: drawable(context, "ic_videocam_white_24dp", own = false)
            // Newer Discord's controller, or 126.21's if it can't be loaded.
            else -> drawable(context, "ic_game_24dp", own = true) ?: drawable(context, "ic_controller_24dp", own = false)
        }
    }

    /** One of Fixes' own drawables ([own]) or Discord's, loaded once. */
    private fun drawable(context: Context, key: String, own: Boolean): Drawable? = icons.getOrPut(key) {
        val resources = if (own) this.resources else context.resources
        val id = if (own) resources?.getIdentifier(key, "drawable", "com.github.yutaplug.fixes") ?: 0 else Utils.getResId(key, "drawable")
        if (id == 0 || resources == null) null else ResourcesCompat.getDrawable(resources, id, null)?.mutate()
    }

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
        /** Every activity icon's green (music, games, video), for every app (Spotify's green, from 126.21's colors). */
        const val ACTIVITY_GREEN = 0xFF1DB954.toInt()

        /** `ActivityFlags.EMBEDDED`: the activity is an app running inside Discord (docs.discord.food). */
        const val EMBEDDED = 1 shl 8
    }
}
