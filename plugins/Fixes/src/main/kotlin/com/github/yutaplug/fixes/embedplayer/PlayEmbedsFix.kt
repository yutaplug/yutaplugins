package com.github.yutaplug.fixes.embedplayer

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.message.embed.EmbedType
import com.discord.api.message.embed.MessageEmbed
import com.discord.stores.StoreStream
import com.discord.utilities.embed.EmbedResourceUtils
import com.discord.utilities.uri.UriHandler
import com.discord.widgets.chat.list.InlineMediaView
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.PlayTurns
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.audioplayer.FloatingPlayer
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.forwardlook.ForwardLook
import com.google.android.material.card.MaterialCardView
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * Plays embeds in the chat instead of in the browser: YouTube, Twitch, TikTok, SoundCloud and Spotify with
 * [StreamPlayer], and embeds with a video file (fxtwitter and such) with Discord's own player. Nothing is asked for,
 * and no player made, before play is tapped. Pictures keep opening Discord's viewer.
 */
internal class PlayEmbedsFix :
    Fix(
        id = "PlayEmbeds",
        title = "Play embeds",
        description = "YouTube, Twitch, TikTok, SoundCloud and Spotify embeds play in the chat instead of opening the browser, " +
            "and so do videos from sites like fxtwitter. Spotify only has 30-second previews.",
    ) {
    override val alsoReplaces = listOf("PlayableEmbeds", "Fluff")

    private val wholeOption = FixOption(
        key = "playEmbedsWholeCard",
        title = "Replace the whole embed card",
        description = "Play videos in place of the whole embed, sized to the video, instead of only in its preview image.",
        default = false,
        header = "Videos",
    )
    private val turnOption = FixOption(
        key = "playEmbedsLandscape",
        title = "Rotate fullscreen to landscape",
        description = "Rotate the screen to landscape when you open a landscape video in fullscreen.",
        default = false,
    )
    private val alongOption = FixOption(
        key = "playEmbedsAlong",
        title = "Don't pause other apps",
        description = "Music and videos in other apps, like YouTube's popup player, go on while an embed plays.",
        default = false,
    )
    private val severalOption = FixOption(
        key = "playEmbedsSeveral",
        title = "Play several at once",
        description = "Starting an embed doesn't stop the others, up to 4 at once. Uses more memory, battery and data.",
        default = false,
    )
    private val skipChoice = FixChoice(
        key = "playEmbedsSkip",
        title = "Double tap to skip",
        description = "Double tap the left or right side of a YouTube, Twitch or TikTok video to go back or forward by this much. " +
            "Keep tapping to go further.",
        choices = listOf("Off" to "0") + listOf("5", "10", "15", "20", "30", "60").map { "$it seconds" to it },
        default = "10",
    )
    private val qualityChoice = FixChoice(
        key = "playEmbedsQuality",
        title = "Default quality",
        description = "A video that doesn't have it plays in the next lower one. Auto picks what fits your screen and connection.",
        choices = listOf("Auto" to "0") + listOf("1080", "720", "480", "360", "240", "144").map { "${it}p" to it },
        default = "1080",
        header = "YouTube",
    )
    override val fixOptions = listOf(wholeOption, turnOption, alongOption, severalOption)
    override val fixChoices = listOf(skipChoice, qualityChoice)

    private val cardId by lazy { Utils.getResId("chat_list_item_embed_container_card", "id") }
    private val rowKey by lazy { Utils.getResId("view_premium_marketing_nitro_boost_count", "id") }
    private val chatId by lazy { Utils.getResId("chat_list_recycler", "id") }

    private var players: EmbedPlayers? = null
    private var focus: SharedFocus? = null
    private var fullscreen: FullscreenPlayer? = null
    private val answers = SiteAnswers()
    private val rows: MutableSet<EmbedRow> = Collections.newSetFromMap(WeakHashMap())

    /** What each embed's link plays, so that scrolling doesn't match it again. */
    private val links = object : LinkedHashMap<String, ServiceLink?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ServiceLink?>?) = size > 200
    }

    override fun start(context: Context) {
        val app = context.applicationContext
        val players = EmbedPlayers({ isOptionOn(severalOption) }) { StreamPlayer(app, logger, answers, host) }
        this.players = players
        focus = SharedFocus(app, { isOptionOn(severalOption) && othersPause() }) { players.all }
        PlayTurns.join(this) {
            players.pauseAll()
            stopFiles()
        }
        val screen = FullscreenPlayer(logger, { isOptionOn(turnOption) }) { activity, player ->
            VideoStage(activity, player, resources, true, stageActions)
        }
        fullscreen = screen
        screen.start(patcher)
        (context.applicationContext as? Application)?.registerActivityLifecycleCallbacks(screens)

        // Not `onConfigure`: Discord draws the embed again later, and takes its views back with that.
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java.getDeclaredMethod("configureUI", WidgetChatListAdapterItemEmbed.Model::class.java),
            Hook { call ->
                val row = (call.thisObject as WidgetChatListAdapterItemEmbed).itemView
                try {
                    bind(row, (call.args[0] as WidgetChatListAdapterItemEmbed.Model).embedEntry)
                } catch (e: Throwable) {
                    logger.error("Couldn't make an embed playable", e)
                }
            },
        )
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call -> turnViewer(call.thisObject as WidgetMedia) },
        )
        redrawChats()
    }

    override fun stop(context: Context) {
        (context.applicationContext as? Application)?.unregisterActivityLifecycleCallbacks(screens)
        main.removeCallbacks(pauseWhenLeft)
        fullscreen?.stop()
        fullscreen = null
        players?.stopAll()
        players = null
        focus?.stop()
        focus = null
        PlayTurns.leave(this)
        floating.remove()
        floatingSong = null
        answers.clear()
        for (row in ArrayList(rows)) {
            row.giveBack()
            row.key = ""
        }
        rows.clear()
        links.clear()
        redrawChats()
    }

    /**
     * All of them are read when they're needed: starting again would stop what's playing. Only [severalOption] stops
     * it, since players made with and without it would pause each other.
     */
    override fun onOptionChanged(option: FixOption) {
        if (option !== severalOption) return
        players?.stopAll()
        stopFiles()
    }

    override fun onChoiceChanged(choice: FixChoice) {}

    private fun redrawChats() {
        Utils.mainThread.post {
            for (screen in OpenActivities.all()) {
                val root = screen.window?.peekDecorView() as? ViewGroup ?: continue
                root.findViewById<RecyclerView>(chatId)?.adapter?.notifyDataSetChanged()
            }
        }
    }

    // region rows

    private fun bind(view: View, entry: EmbedEntry) {
        val embed = entry.embed
        val card = view.findViewById<MaterialCardView>(cardId) ?: return
        val known = card.getTag(rowKey) as? EmbedRow
        val service = serviceOf(embed)
        val file = if (service == null && embed.k() != EmbedType.GIFV) embed.m()?.b() else null
        if (service == null && file == null) {
            if (known != null && known.key.isNotEmpty()) {
                known.giveBack()
                known.key = ""
            }
            return
        }
        // Pictures and videos in embeds are turned off in Discord's settings: they stay links.
        val settings = StoreStream.getUserSettings()
        val media = settings.isEmbedMediaInlined && settings.isRenderEmbedsEnabled
        val row = known ?: EmbedRow(card).also {
            card.setTag(rowKey, it)
            rows.add(it)
        }
        val key = "${entry.message.id} ${entry.embedIndex} ${embed.l()}"
        if (row.key != key) {
            row.giveBack()
            row.key = key
        }
        row.drawnAgain()
        if (service == null) {
            if (media) bindFile(row, entry, file!!)
        } else if (service.service.audio) {
            bindSong(row, entry, service)
        } else if (media) {
            bindVideo(row, entry, service)
        }
    }

    private fun serviceOf(embed: MessageEmbed): ServiceLink? {
        val url = embed.l() ?: return null
        // A bot's own embed that just links somewhere isn't that site's.
        if (embed.k() == EmbedType.RICH && embed.m() == null) return null
        if (links.containsKey(url)) return links[url]
        val found = EmbedLinks.find(url) ?: EmbedLinks.find(embed.m()?.c())
        links[url] = found
        return found
    }

    private fun roomIn(row: EmbedRow, entry: EmbedEntry): Int {
        val context = row.content.context
        return EmbedResourceUtils.INSTANCE.computeMaximumImageWidthPx(context) - ForwardLook.indent(context, entry.message)
    }

    private fun bindVideo(row: EmbedRow, entry: EmbedEntry, link: ServiceLink) {
        val play = View.OnClickListener { playVideo(row, entry, link) }
        when {
            row.videoBox.visibility == View.VISIBLE -> {
                if (row.videoBox === row.inline) {
                    // Its own play button would hand the site's page to Discord's player.
                    row.coverInline(play)
                } else {
                    row.fitPicture(roomIn(row, entry))
                    row.picture.setOnClickListener(play)
                    row.playIcon.visibility = View.VISIBLE
                    row.takeIcon(play)
                }
            }
            // Only a small picture next to the text: the video takes the whole card then.
            row.thumbnail.visibility == View.VISIBLE -> row.thumbnail.setOnClickListener(play)
            else -> return
        }
        // The message was drawn in a new row while its video plays.
        if (row.player != null) return
        players?.of(row.key)?.let { showStage(row, entry, it) }
    }

    private fun playVideo(row: EmbedRow, entry: EmbedEntry, link: ServiceLink) {
        val players = players ?: return
        val playback = Playback(row.key, link, entry.message.channelId, entry.message.id, entry.embed.j() ?: link.service.title)
        showStage(row, entry, players.start(playback))
    }

    private fun showStage(row: EmbedRow, entry: EmbedEntry, player: StreamPlayer) {
        val stage = VideoStage(row.content.context, player, resources, false, stageActions)
        val whole = isOptionOn(wholeOption) || row.videoBox.visibility != View.VISIBLE
        val video = entry.embed.m()
        // The embed's size is the site's player, which is close enough to the video's.
        val size = row.sizeOf(video?.d()?.takeIf { it > 0 } ?: 1280, video?.a()?.takeIf { it > 0 } ?: 720, roomIn(row, entry))
        row.put(stage, whole, size.first, size.second)
    }

    private fun bindSong(row: EmbedRow, entry: EmbedEntry, link: ServiceLink) {
        val context = row.content.context
        val bar = row.bar ?: SongBar(context, songActions)
        row.showBar(bar)
        val hasCover = row.pictureBox.visibility == View.VISIBLE
        bar.coverIcon = if (hasCover) row.playIcon else null
        bar.show(row.key, link)
        songs[bar] = entry
        if (hasCover) {
            row.fitPicture(roomIn(row, entry))
            val play = View.OnClickListener { bar.toggle() }
            row.picture.setOnClickListener(play)
            row.takeIcon(play)
        }
    }

    /** Which embed each bar is for. The entry has no views in it. */
    private val songs = WeakHashMap<SongBar, EmbedEntry>()

    // endregion

    // region video files

    private fun bindFile(row: EmbedRow, entry: EmbedEntry, video: String) {
        val embed = entry.embed
        val size = embed.m()
        val view = View.OnClickListener { openViewer(it.context, embed, video) }
        if (row.inline.visibility == View.VISIBLE) {
            // Discord plays these in place itself, but a tap next to the play button opened the browser.
            row.inline.setOnClickListener(view)
            return
        }
        val room = roomIn(row, entry)
        if (row.pictureBox.visibility != View.VISIBLE && !row.showStill(video, size?.d() ?: 0, size?.a() ?: 0, row.widthIn(room))) return
        row.fitPicture(room)
        row.picture.setOnClickListener(view)
        row.playIcon.visibility = View.VISIBLE
        row.takeIcon { playFile(row, embed, video, room) }
        if (row.player != null) row.player?.setOnClickListener(view)
    }

    private fun playFile(row: EmbedRow, embed: MessageEmbed, video: String, room: Int) {
        val players = players ?: return
        if (!isOptionOn(severalOption)) {
            players.stopAll()
            stopFiles()
        }
        PlayTurns.start(this)
        val whole = isOptionOn(wholeOption)
        val place = row.picture.layoutParams
        val real = embed.m()
        val size = if (whole && (real?.d() ?: 0) > 0 && (real?.a() ?: 0) > 0) row.sizeOf(real!!.d()!!, real.a()!!, room) else Pair(place.width, place.height)
        try {
            val view = row.discordPlayer(video, size.first, size.second) ?: return
            view.setOnClickListener { openViewer(it.context, embed, video) }
            row.put(view, whole, size.first, size.second)
            // Once it's on screen: it starts over when it's added.
            val playing = row.key
            view.post {
                if (row.key == playing && row.player === view) view.findViewById<View>(Utils.getResId("inline_media_play_button", "id"))?.performClick()
            }
            view.addOnAttachStateChangeListener(FileLeft(row))
        } catch (e: Throwable) {
            logger.error("Couldn't play an embed's video", e)
            row.removePlayer()
            openViewer(row.content.context, embed, video)
        }
    }

    /** Scrolled away, it has stopped: the embed is back when it's scrolled to again. */
    private inner class FileLeft(row: EmbedRow) : View.OnAttachStateChangeListener {
        private val row = WeakReference(row)

        override fun onViewAttachedToWindow(view: View) {}

        override fun onViewDetachedFromWindow(view: View) {
            // Not while Android is still taking the row's views apart.
            view.post { row.get()?.let { if (it.player === view && !view.isAttachedToWindow) it.removePlayer() } }
        }
    }

    private fun stopFiles() {
        for (row in ArrayList(rows)) if (row.player is InlineMediaView) row.removePlayer()
    }

    private fun openViewer(context: Context, embed: MessageEmbed, video: String) {
        val size = embed.m()
        val still = EmbedResourceUtils.INSTANCE.getPreviewImage(embed)?.a ?: VideoViewer.stillOf(video)
        try {
            VideoViewer.open(context, embed.j(), size?.c() ?: video, video, still, size?.d(), size?.a())
        } catch (e: Throwable) {
            logger.error("Couldn't open an embed's video", e)
            WidgetMedia::class.java.getField("Companion").get(null).let { (it as WidgetMedia.Companion).launch(context, embed) }
        }
    }

    /** Turns Discord's viewer for a landscape video. It's a screen of its own, so the chat stays as it is. */
    private fun turnViewer(viewer: WidgetMedia) {
        if (!isOptionOn(turnOption)) return
        try {
            val extras = viewer.mostRecentIntent
            if (!extras.hasExtra("INTENT_MEDIA_SOURCE") || extras.extras?.get("INTENT_MEDIA_SOURCE") == null) return
            if (extras.getIntExtra("INTENT_MEDIA_WIDTH", 0) <= extras.getIntExtra("INTENT_MEDIA_HEIGHT", 0)) return
            FullscreenPlayer.turn(viewer.requireActivity(), ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
        } catch (e: Throwable) {
            logger.error("Couldn't turn the viewer", e)
        }
    }

    // endregion

    private val stageActions = object : VideoStage.Actions {
        override fun toggleFullscreen(stage: VideoStage) {
            val screen = fullscreen ?: return
            val from = ChannelListParts.activityOf(stage.context)
            if (from != null && !stage.player.isFullscreen) screen.open(from, stage.player) else screen.close()
        }

        override fun openLink(context: Context, playback: Playback) {
            val link = playback.link
            val seconds = playback.refusedAt / 1000
            if (link.service == Service.YOUTUBE && seconds > 0) {
                // Goes on where it stopped here.
                UriHandler.INSTANCE.handle(context, "https://www.youtube.com/watch?v=${link.id}&t=${seconds}s", false, false, null)
            } else {
                browse(context, link)
            }
        }

        override fun close(stage: VideoStage) {
            fullscreen?.let { if (it.player === stage.player) it.close() }
            stage.player.stop()
        }

        override fun skipSeconds(): Int = choiceOf(skipChoice).toIntOrNull() ?: 0
    }

    private val songActions = object : SongBar.Actions {
        override fun playerOf(key: String): StreamPlayer? = players?.of(key)

        override fun play(bar: SongBar) {
            val entry = songs[bar] ?: return
            val link = serviceOf(entry.embed) ?: return
            val players = players ?: return
            // The newest one gets the floating player.
            floatingSong = null
            val playback = Playback(bar.key, link, entry.message.channelId, entry.message.id, entry.embed.j() ?: link.service.title)
            players.start(playback).showIn(bar)
        }

        override fun openLink(context: Context, link: ServiceLink) = browse(context, link)
    }

    private fun browse(context: Context, link: ServiceLink) {
        UriHandler.INSTANCE.handle(context, link.url, false, false, null)
    }

    /** Other apps pause for embeds unless that's off, but a call doesn't: it would lose the sound it has. */
    private fun othersPause() = !isOptionOn(alongOption) && StoreStream.getVoiceChannelSelected().selectedVoiceChannelId <= 0

    private val host = object : StreamPlayer.Host {
        override fun defaultSide(): Int = choiceOf(qualityChoice).toIntOrNull() ?: 1080

        override fun several(): Boolean = isOptionOn(severalOption)

        override fun pausesOtherApps(): Boolean = !isOptionOn(severalOption) && othersPause()

        override fun onStarts() {
            PlayTurns.start(this@PlayEmbedsFix)
            if (!isOptionOn(severalOption)) stopFiles()
        }

        override fun onStopped(player: StreamPlayer, playback: Playback) {
            players?.remove(player)
            if (floatingSong === player) floatingSong = null
            for (row in ArrayList(rows)) {
                if (row.key != playback.key) continue
                if (row.player is VideoStage) row.removePlayer()
                row.bar?.refresh()
            }
        }

        /** In place of the whole card, the card comes back. */
        override fun onEnded(player: StreamPlayer, playback: Playback) {
            if (playback.link.service.audio || player.isFullscreen || !isOptionOn(wholeOption)) return
            main.post { if (player.playback === playback && playback.ended) player.stop() }
        }

        override fun onChanged() {
            focus?.update()
        }

        override fun onProgress() = updateFloating()
    }

    // region floating player

    /** What the floating player is for, while it's shown. */
    private var floatingSong: StreamPlayer? = null
    private val visibleArea = Rect()

    private val floating: FloatingPlayer = FloatingPlayer(object : FloatingPlayer.Actions {
        override fun toggle() {
            floatingSong?.toggle()
        }

        override fun open() {
            val now = floatingSong?.playback ?: return
            StoreStream.getMessagesLoader().jumpToMessage(now.channelId, now.messageId)
        }

        override fun close() {
            val song = floatingSong
            song?.playback?.floatingClosed = true
            song?.pause()
            // Another song may still play.
            updateFloating()
        }
    })

    /**
     * A song whose message isn't on screen gets the audio player's floating player. There's one: it stays with its
     * song, also paused, until that's closed or on screen again, and then goes to the newest other one that plays.
     */
    private fun updateFloating() {
        val screen = OpenActivities.front()
        val player = if (screen == null) null else floatingSong?.takeIf { floats(it) } ?: players?.all?.lastOrNull { it.wantsToPlay && floats(it) }
        floatingSong = player
        val now = player?.playback
        if (screen == null || player == null || now == null) {
            floating.hide()
            return
        }
        val length = player.length
        val fraction = if (length > 0) Math.min(1f, player.position.toFloat() / length) else 0f
        floating.show(screen, now.stream?.title ?: now.title, now.link.service.title, player.wantsToPlay, fraction, false)
    }

    private fun floats(player: StreamPlayer): Boolean {
        val now = player.playback ?: return false
        if (!now.link.service.audio || now.problem != null) return false
        if (onScreen(now)) {
            // Played again from its message.
            if (player.isPlaying) now.floatingClosed = false
            return false
        }
        return !now.floatingClosed
    }

    private fun onScreen(now: Playback): Boolean {
        val front = OpenActivities.front()?.window?.peekDecorView() ?: return false
        for (row in rows) {
            val bar = row.bar ?: continue
            if (bar.key == now.key && bar.isShown && bar.rootView === front && bar.getGlobalVisibleRect(visibleArea)) return true
        }
        return false
    }

    // endregion

    // region leaving the app

    private val main = Handler(Looper.getMainLooper())
    private var resumed: WeakReference<Activity>? = null

    /** Nothing of Discord came to the front after a screen left it. */
    private val pauseWhenLeft = Runnable { if (resumed?.get() == null) players?.pauseAll() }

    private val screens = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            resumed = WeakReference(activity)
            main.removeCallbacks(pauseWhenLeft)
        }

        override fun onActivityPaused(activity: Activity) {
            fullscreen?.onLeft(activity)
            if (resumed?.get() === activity || resumed == null) {
                resumed = null
                main.removeCallbacks(pauseWhenLeft)
                main.postDelayed(pauseWhenLeft, 700)
            }
        }

        override fun onActivityDestroyed(activity: Activity) {
            fullscreen?.onLeft(activity)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

        override fun onActivityStarted(activity: Activity) {}

        override fun onActivityStopped(activity: Activity) {}

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    }

    // endregion
}
