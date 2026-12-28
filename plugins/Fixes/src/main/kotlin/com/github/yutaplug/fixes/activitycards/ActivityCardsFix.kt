package com.github.yutaplug.fixes.activitycards

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.cardview.widget.CardView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.res.ResourcesCompat
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.activity.Activity
import com.discord.api.activity.ActivityType
import com.discord.app.AppComponent
import com.discord.models.presence.Presence
import com.discord.utilities.icon.IconUtils
import com.discord.utilities.presence.PresenceUtils
import com.discord.widgets.user.presence.ViewHolderGameRichPresence
import com.discord.widgets.user.presence.ViewHolderMusicRichPresence
import com.discord.widgets.user.presence.ViewHolderPlatformRichPresence
import com.discord.widgets.user.presence.ViewHolderStageChannelRichPresence
import com.discord.widgets.user.presence.ViewHolderStreamRichPresence
import com.discord.widgets.user.presence.ViewHolderUserRichPresence
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi

/**
 * The activity cards on profiles as in newer Discord: a green timer with an icon, a progress bar for music and videos,
 * and the small picture on the big one's corner.
 *
 * The sheet draws a card with `configureUi` and then starts its clock with `configureUiTimestamp`, as "All activities on
 * profiles" does for the cards it adds. So that one method, called once each time a card is drawn, is where it's all
 * done: Discord's own clock isn't started, and the views added here keep time themselves while they can be seen.
 * Spotify's card has such a bar already and keeps its clock. Streams and stages have no timer in newer Discord's cards,
 * and stay as they are. The order of the activities is newer Discord's too ([ActivityOrder]).
 */
internal class ActivityCardsFix :
    Fix(
        "ActivityCards",
        "Newer activity cards",
        "Activities on profiles look like in newer Discord: a timer with an icon that keeps counting after a day, a " +
            "progress bar for music and videos, how many are in a game's party, and the small picture on the corner of " +
            "the big one.",
    ) {
    override fun start(context: Context) {
        sortActivities()
        // Discord asks for these as JPEGs, which fill see-through pictures with white.
        patcher.patch(
            IconUtils::class.java.getDeclaredMethod(
                "getAssetImage",
                java.lang.Long::class.java,
                String::class.java,
                Integer.TYPE,
            ),
            Hook { call ->
                val link = call.result as? String ?: return@Hook
                if (link.startsWith(ASSETS)) call.result = link.replace(".jpg?size=", ".png?size=")
            },
        )
        patcher.patch(
            ViewHolderUserRichPresence::class.java.getDeclaredMethod(
                "configureUiTimestamp",
                Activity::class.java,
                AppComponent::class.java,
            ),
            PreHook { call ->
                val activity = call.args[0] as? Activity ?: return@PreHook
                val card = call.thisObject as ViewHolderUserRichPresence
                if (card is ViewHolderStreamRichPresence || card is ViewHolderStageChannelRichPresence) return@PreHook
                if (card.root.visibility != View.VISIBLE) return@PreHook
                try {
                    moveSmallImage(card)
                    brightenText(card)
                    if (card is ViewHolderMusicRichPresence) {
                        ProgressRow.restyle(card.root)
                        return@PreHook
                    }
                    showTime(card, activity)
                    card.disposeTimer()
                    call.result = null
                } catch (e: Throwable) {
                    logger.error("Couldn't change an activity's card", e)
                }
            },
        )
    }

    /**
     * The profile's first activity is the one its card shows. This runs once for each update of an open profile's
     * presence, before Discord looks up the first activity's app. The hook is on the method Rx calls, since Android could
     * compile the typed one it passes the presence to into it.
     */
    private fun sortActivities() {
        patcher.patch(
            Class.forName("com.discord.widgets.user.presence.ModelRichPresence\$Companion\$get\$1")
                .getDeclaredMethod("call", Any::class.java),
            PreHook { call ->
                val presence = call.args[0] as? Presence ?: return@PreHook
                val activities = presence.activities ?: return@PreHook
                if (activities.size < 2) return@PreHook
                try {
                    val sorted = ActivityOrder.sorted(activities)
                    if (sorted != activities) call.args[0] = Presence(presence.status, presence.clientStatuses, sorted)
                } catch (e: Throwable) {
                    logger.error("Couldn't sort someone's activities", e)
                }
            },
        )
    }

    private fun brightenText(card: ViewHolderUserRichPresence) {
        val color = ThemeUi.color(card.root.context, "colorTextNormal", card.richPresenceTitle.currentTextColor)
        card.richPresenceDetails?.setTextColor(color)
        card.richPresenceState?.setTextColor(color)
    }

    /** "1 of 2" for a game's party. Then its text no longer ends with Discord's own "(1 of 2)". */
    private fun partyOf(card: ViewHolderUserRichPresence, activity: Activity): String? {
        if (activity.p() != ActivityType.PLAYING || ((activity.g() ?: 0) and EMBEDDED) != 0) return null
        val party = activity.i() ?: return null
        val people = PresenceUtils.INSTANCE.getCurrentSize(party)
        val room = PresenceUtils.INSTANCE.getMaxSize(party)
        if (people <= 0 || room <= 0) return null
        val state = activity.l()?.trim()
        if (!state.isNullOrEmpty() && card !is ViewHolderPlatformRichPresence) {
            val line = if (card is ViewHolderGameRichPresence) card.richPresenceState else card.richPresenceDetails
            line?.text = state
        }
        return "$people of $room"
    }

    /**
     * Puts the small picture over the big one's bottom right corner, in a ring of the card's color, and gives the text
     * the room it had.
     */
    private fun moveSmallImage(card: ViewHolderUserRichPresence) {
        val small = card.richPresenceImageSmall ?: return
        val large = card.richPresenceImageLarge
        val place = small.layoutParams as? ConstraintLayout.LayoutParams ?: return
        // The card's views are reused, and stay as they were made here.
        if (place.bottomToBottom == large.id) return
        val ring = ThemeUi.dp(small.context, RING)
        val size = ThemeUi.dp(small.context, SMALL_SIZE) + 2 * ring
        place.width = size
        place.height = size
        small.setPadding(ring, ring, ring, ring)
        val behind = ((large.parent as? View)?.parent as? CardView)?.cardBackgroundColor?.defaultColor
            ?: ThemeUi.color(small.context, "colorBackgroundPrimary", Color.TRANSPARENT)
        small.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(behind)
        }
        place.setMargins(0, 0, 0, 0)
        place.marginStart = 0
        place.marginEnd = 0
        place.startToEnd = NONE
        place.topToTop = NONE
        place.endToEnd = large.id
        place.bottomToBottom = large.id
        small.layoutParams = place
        val over = ThemeUi.dp(small.context, SMALL_OVER).toFloat()
        small.translationX = if (small.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) -over else over
        small.translationY = over
        small.bringToFront()

        val texts = card.richPresenceTitle.parent as? View ?: return
        val room = texts.layoutParams as? ConstraintLayout.LayoutParams ?: return
        room.endToStart = NONE
        room.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
        room.marginEnd = 0
        texts.layoutParams = room
    }

    private fun showTime(card: ViewHolderUserRichPresence, activity: Activity) {
        val type = activity.p()
        val timed = type == ActivityType.PLAYING || type == ActivityType.LISTENING ||
            type == ActivityType.WATCHING || type == ActivityType.COMPETING
        val sent = activity.o()
        val timing = if (!timed) {
            null
        } else {
            ActivityTiming(
                sent?.c() ?: 0,
                sent?.b() ?: 0,
                activity.d(),
                type == ActivityType.LISTENING,
                type == ActivityType.WATCHING,
            )
        }
        card.richPresenceTime?.visibility = View.GONE

        val texts = card.richPresenceTitle.parent as LinearLayout
        val body = card.richPresenceImageLarge.parent as ConstraintLayout
        val forTimer = timing?.takeIf { it.hasTimer }
        val forBar = timing?.takeIf { it.hasBar }

        var timer = texts.findViewWithTag<TimerRow>(TIMER)
        if (timer == null && forTimer != null) {
            timer = TimerRow(texts.context, card.richPresenceTime)
            timer.tag = TIMER
            texts.addView(
                timer,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = ThemeUi.dp(texts.context, 2) },
            )
        }
        if (forTimer != null) {
            timer?.setIcons(iconFor(activity), icon("ic_hourglass_24dp"))
            timer?.setParty(partyOf(card, activity)) { icon("new_icon_group") }
        }
        timer?.follow(forTimer)

        var bar = body.findViewWithTag<ProgressRow>(BAR)
        if (bar == null && forBar != null) {
            bar = ProgressRow(body.context)
            bar.tag = BAR
            addBar(body, bar)
        }
        bar?.follow(forBar)
    }

    /** Under the pictures and the text, with the card's buttons below it. */
    private fun addBar(body: ConstraintLayout, bar: ProgressRow) {
        val barrier = ThemeUi.resourceId("barrier", "id")
        val place = ConstraintLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT)
        place.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
        place.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
        place.topToBottom = barrier
        place.topMargin = ThemeUi.dp(body.context, 16)
        body.addView(bar, place)
        val button = body.findViewById<View>(ThemeUi.resourceId("rich_presence_primary_button", "id")) ?: return
        val below = button.layoutParams as ConstraintLayout.LayoutParams
        below.topToBottom = bar.id
        button.layoutParams = below
    }

    private fun iconFor(activity: Activity): Drawable? = icon(
        when {
            ((activity.g() ?: 0) and EMBEDDED) != 0 -> "ic_activities_24dp"
            activity.p() == ActivityType.LISTENING -> "ic_activity_listening_24dp"
            activity.p() == ActivityType.WATCHING -> "ic_activity_watching_24dp"
            else -> "ic_game_24dp"
        },
    )

    /** One of Fixes' own drawables, with a color of its own. */
    private fun icon(name: String): Drawable? {
        val own = resources ?: return null
        val id = own.getIdentifier(name, "drawable", "com.github.yutaplug.fixes")
        return if (id == 0) null else ResourcesCompat.getDrawable(own, id, null)?.mutate()
    }

    override fun stop(context: Context) {}

    private companion object {
        const val TIMER = "FixesActivityTimer"
        const val BAR = "FixesActivityBar"

        /** Newer Discord's sizes, for 126.21's 64dp picture. */
        const val SMALL_SIZE = 26
        const val RING = 3
        const val SMALL_OVER = 4 + RING

        const val ASSETS = "https://cdn.discordapp.com/app-assets/"

        /** ConstraintLayout's "not tied to anything". */
        const val NONE = -1

        /** The flag of a Discord activity, one played in a call or chat. */
        const val EMBEDDED = 1 shl 8
    }
}
