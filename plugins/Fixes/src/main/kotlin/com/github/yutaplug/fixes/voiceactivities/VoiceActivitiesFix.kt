package com.github.yutaplug.fixes.voiceactivities

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.activity.ActivityType
import com.discord.models.presence.Presence
import com.discord.models.user.User
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.discord.utilities.mg_recycler.MGRecyclerDataPayload
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.discord.widgets.channels.list.items.ChannelListItemVoiceUser
import com.discord.widgets.voice.sheet.CallParticipantsAdapter
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.activities.ActivityInstance
import com.github.yutaplug.fixes.activities.ActivityInstances
import com.github.yutaplug.fixes.profileboard.GameCatalog
import rx.Subscription
import java.util.WeakHashMap

/**
 * What people in voice channels are playing, as in newer Discord: a game's icon at the end of their row in the channel
 * list and the voice sheet, or the activities icon while they're in one of the channel's activities, whose own icon is
 * at the end of the channel's row.
 *
 * Games come from people's presences, activities from [ActivityInstances], icons from [GameCatalog]. Rows are drawn as
 * Discord sets them up, and again (only the icons) when any of those three change.
 */
internal class VoiceActivitiesFix :
    Fix(
        "VoiceActivities",
        "Games and activities in voice channels",
        "Shows the game people in voice channels are playing, and the channel's running activity and who's in it, in " +
            "the channel list and the voice sheet.",
    ) {
    /** Who a row shows. Only ids: it's the value of a map with weak keys. */
    private class Person(val userId: Long, val channelId: Long, val inSheet: Boolean)

    // Rows with the ids of what they show. Main thread only.
    private val people = WeakHashMap<View, Person>()
    private val channels = WeakHashMap<View, Long>()

    private val gameId = View.generateViewId()
    private val playingId = View.generateViewId()
    private val runningId = View.generateViewId()

    /** Discord's own snapshot of everyone's presence, which it replaces with each change. */
    @Volatile private var presences: Map<Long, Presence> = emptyMap()

    private var following: Subscription? = null

    @Volatile private var refreshing = false

    /** Main thread: the apps to look up and the people to follow, together once the list has been set up. */
    private val wantedApps = HashSet<Long>()
    private val wantedPeople = HashMap<Long, HashSet<Long>>()
    private var asking = false

    /**
     * The people followed for their presence, by server, for the last [MAX_SERVERS] servers: in big servers Discord
     * only sends those of the people it's told about.
     */
    private val followed = LinkedHashMap<Long, HashSet<Long>>(4, 0.75f, true)

    private val onInstance: (ActivityInstance) -> Unit = { refreshIn(0L) }

    override fun start(context: Context) {
        ActivityInstances.start(id)
        ActivityInstances.listeners.add(onInstance)
        GameCatalog.listen(id) { refreshIn(0L) }
        // Any presence can change this, so at most once a second, and then only for the rows there are.
        following = StoreStream.getPresences().observeAllPresences().subscribe {
            presences = this ?: emptyMap()
            refreshIn(PRESENCE_WAIT_MS)
        }

        patcher.patch(
            WidgetChannelsListAdapter.ItemVoiceUser::class.java
                .getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, ChannelListItem::class.java),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemVoiceUser ?: return@Hook
                val row = (call.thisObject as WidgetChannelsListAdapter.ItemVoiceUser).itemView
                showPerson(row, item.user, item.channel.k(), false)
            },
        )
        patcher.patch(
            CallParticipantsAdapter.ViewHolderUser::class.java
                .getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, MGRecyclerDataPayload::class.java),
            Hook { call ->
                val item = call.args[1] as? CallParticipantsAdapter.ListItem.VoiceUser ?: return@Hook
                val row = (call.thisObject as CallParticipantsAdapter.ViewHolderUser).itemView
                val person = item.participant
                showPerson(row, person.user, person.voiceState?.a() ?: 0L, true)
            },
        )
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelVoice::class.java
                .getDeclaredMethod("onConfigure", Int::class.javaPrimitiveType, ChannelListItem::class.java),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemVoiceChannel ?: return@Hook
                val row = (call.thisObject as WidgetChannelsListAdapter.ItemChannelVoice).itemView
                val channelId = item.channel.k()
                channels[row] = channelId
                guarded { drawChannel(row, channelId) }
            },
        )
    }

    private inline fun guarded(draw: () -> Unit) {
        try {
            draw()
        } catch (e: Throwable) {
            logger.error("Couldn't show what's being played in a voice channel", e)
        }
    }

    // region people

    private fun showPerson(row: View, user: User, channelId: Long, inSheet: Boolean) = guarded {
        val person = Person(user.id, channelId, inSheet)
        people[row] = person
        if (!user.isBot && channelId != 0L && !presences.containsKey(user.id)) follow(user.id, channelId)
        drawPerson(row, person)
    }

    private fun drawPerson(row: View, person: Person) {
        val playing = ActivityInstances.isPlaying(person.userId, person.channelId)
        // Being in an activity is also a game in their presence: only the activities icon is shown then.
        val icon = if (playing) null else gameIcon(person.userId)

        var game = row.findViewById<SimpleDraweeView>(gameId)
        if (icon == null) {
            game?.visibility = View.GONE
        } else {
            if (game == null) {
                game = SimpleDraweeView(row.context).apply { id = gameId }
                MGImages.setRoundingParams(game, ThemeUi.dp(row.context, 3).toFloat(), false, null, null, null)
                if (!addTo(row, game, person.inSheet)) return
            }
            setIcon(game, icon)
        }

        var mark = row.findViewById<ImageView>(playingId)
        if (!playing) {
            mark?.visibility = View.GONE
        } else {
            if (mark == null) {
                mark = activitiesIcon(row.context, person.inSheet) ?: return
                if (!addTo(row, mark, person.inSheet)) return
            }
            mark.visibility = View.VISIBLE
        }
    }

    /** The icon of the game in [userId]'s presence, or null: none, or not known (yet). */
    private fun gameIcon(userId: Long): String? {
        val activities = presences[userId]?.activities ?: return null
        val app = activities.firstOrNull { it.p() == ActivityType.PLAYING && it.a() != null }?.a() ?: return null
        val info = GameCatalog.get(app)
        if (info == null) want(app)
        return info?.iconUrl
    }

    private fun activitiesIcon(context: Context, inSheet: Boolean): ImageView? {
        val own = resources ?: return null
        val drawable = own.getIdentifier("ic_activities_24dp", "drawable", "com.github.yutaplug.fixes")
        if (drawable == 0) return null
        return ImageView(context).apply {
            id = playingId
            setImageDrawable(ResourcesCompat.getDrawable(own, drawable, null))
            // The color of the row's other icons.
            setColorFilter(ThemeUi.color(context, if (inSheet) "colorInteractiveNormal" else "colorChannelDefault", GREY))
            contentDescription = "In an activity"
        }
    }

    /** Puts [icon] with the row's own ones: after the microphone in the channel list, after the camera in the sheet. */
    private fun addTo(row: View, icon: View, inSheet: Boolean): Boolean {
        val name = if (inSheet) "voice_user_list_item_video_indicator" else "channels_item_voice_user_microphone"
        val neighbor = row.findViewById<View>(ThemeUi.resourceId(name, "id")) ?: return false
        val icons = neighbor.parent as? LinearLayout ?: return false
        val size = ThemeUi.dp(row.context, 16)
        val params = LinearLayout.LayoutParams(size, size)
        if (inSheet) params.marginEnd = size else params.marginStart = ThemeUi.dp(row.context, 6)
        icons.addView(icon, icons.indexOfChild(neighbor) + 1, params)
        return true
    }

    // endregion

    // region channels

    private fun drawChannel(row: View, channelId: Long) {
        val app = ActivityInstances.inChannel(channelId).firstOrNull()?.applicationId
        val info = if (app == null) null else GameCatalog.get(app)
        if (app != null && info == null) want(app)
        val icon = info?.iconUrl
        if (icon == null) {
            row.findViewById<View>(runningId)?.visibility = View.GONE
            return
        }
        val view = row.findViewById(runningId) ?: addToChannel(row) ?: return
        view.contentDescription = info.name
        setIcon(view, icon)
    }

    /**
     * Adds the icon right before the row's own icons and counts at its end, and after what else ends there (like the
     * call time), by moving everything that ended at the first of those views to end at the icon.
     */
    private fun addToChannel(row: View): SimpleDraweeView? {
        val root = row as? ConstraintLayout ?: return null
        val next = ThemeUi.resourceId("channels_item_voice_channel_guild_role_subscription_icon", "id")
        val after = root.findViewById<View>(next) ?: return null
        val size = ThemeUi.dp(root.context, 24)
        val icon = SimpleDraweeView(root.context).apply { id = runningId }
        MGImages.setRoundingParams(icon, ThemeUi.dp(root.context, 6).toFloat(), false, null, null, null)
        var i = 0
        while (i < root.childCount) {
            val child = root.getChildAt(i++)
            val params = child.layoutParams as? ConstraintLayout.LayoutParams ?: continue
            if (params.endToStart != next) continue
            params.endToStart = runningId
            child.layoutParams = params
        }
        root.addView(
            icon,
            ConstraintLayout.LayoutParams(size, size).apply {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                endToStart = after.id
                marginEnd = ThemeUi.dp(root.context, 16)
            },
        )
        return icon
    }

    // endregion

    private fun setIcon(view: SimpleDraweeView, url: String) {
        if (view.tag != url) {
            MGImages.setImage(view, url)
            view.tag = url
        }
        view.visibility = View.VISIBLE
    }

    // region looking up

    private fun want(app: Long) {
        wantedApps.add(app)
        askSoon()
    }

    private fun follow(userId: Long, channelId: Long) {
        val guildId = StoreStream.getChannels().getChannel(channelId)?.i() ?: return
        if (guildId <= 0L) return
        val already = followed[guildId]
        if (already != null && (userId in already || already.size >= MAX_PEOPLE)) return
        wantedPeople.getOrPut(guildId) { HashSet() }.add(userId)
        askSoon()
    }

    private fun askSoon() {
        if (asking) return
        asking = true
        Utils.mainThread.post {
            asking = false
            if (wantedApps.isNotEmpty()) GameCatalog.want(ArrayList(wantedApps))
            wantedApps.clear()
            if (wantedPeople.isNotEmpty()) followWanted()
            wantedPeople.clear()
        }
    }

    /** Tells Discord about them all at once: each change of a server's list is a message to the gateway. */
    private fun followWanted() {
        val added = ArrayList<Pair<Long, Long>>()
        val dropped = ArrayList<Pair<Long, Long>>()
        for ((guildId, ids) in wantedPeople) {
            val known = followed.getOrPut(guildId) { HashSet() }
            for (id in ids) if (known.size < MAX_PEOPLE && known.add(id)) added.add(Pair(guildId, id))
        }
        while (followed.size > MAX_SERVERS) {
            val oldest = followed.entries.iterator().next()
            for (id in oldest.value) dropped.add(Pair(oldest.key, id))
            followed.remove(oldest.key)
        }
        subscribe(added, dropped)
    }

    private fun subscribe(added: List<Pair<Long, Long>>, dropped: List<Pair<Long, Long>>) {
        if (added.isEmpty() && dropped.isEmpty()) return
        val store = StoreStream.getGuildSubscriptions()
        StoreStream.getDispatcherYesThisIsIntentional().schedule {
            for ((guildId, userId) in added) store.handleSubscribeMember(guildId, userId)
            for ((guildId, userId) in dropped) store.handleUnsubscribeMember(guildId, userId)
        }
    }

    // endregion

    /** Draws the icons of all rows again, once for all changes within [wait]. */
    private fun refreshIn(wait: Long) {
        if (wait > 0L) {
            if (refreshing) return
            refreshing = true
        }
        Utils.mainThread.postDelayed(
            {
                if (wait > 0L) refreshing = false
                if (following != null) guarded { refresh() }
            },
            wait,
        )
    }

    private fun refresh() {
        for (entry in ArrayList(people.entries)) drawPerson(entry.key ?: continue, entry.value ?: continue)
        for (entry in ArrayList(channels.entries)) drawChannel(entry.key ?: continue, entry.value ?: continue)
    }

    override fun stop(context: Context) {
        following?.unsubscribe()
        following = null
        ActivityInstances.listeners.remove(onInstance)
        ActivityInstances.stop(id)
        GameCatalog.stop(id)
        presences = emptyMap()
        Utils.mainThread.post {
            if (following != null) return@post
            for (row in ArrayList(people.keys)) {
                for (id in intArrayOf(gameId, playingId)) {
                    val icon = row.findViewById<View>(id) ?: continue
                    (icon.parent as? ViewGroup)?.removeView(icon)
                }
            }
            // Its neighbors are laid out from it, so it stays, taking no room.
            for (row in ArrayList(channels.keys)) row.findViewById<View>(runningId)?.visibility = View.GONE
            people.clear()
            channels.clear()
            val dropped = ArrayList<Pair<Long, Long>>()
            for ((guildId, ids) in followed) for (id in ids) dropped.add(Pair(guildId, id))
            followed.clear()
            subscribe(emptyList(), dropped)
        }
    }

    private companion object {
        const val PRESENCE_WAIT_MS = 1000L
        const val MAX_SERVERS = 2
        const val MAX_PEOPLE = 60
        const val GREY = 0xFF8E9297.toInt()
    }
}
