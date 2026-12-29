package com.github.yutaplug.fixes.audioplayer

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.wrappers.ChannelWrapper
import com.discord.api.channel.ChannelUtils
import com.discord.player.AppMediaPlayer
import com.discord.player.MediaSource
import com.discord.player.MediaType
import com.discord.stores.StoreStream
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.github.yutaplug.fixes.AttachmentCardSlots
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.PlayTurns
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.exoplayer2.ui.DefaultTimeBar
import com.google.android.exoplayer2.ui.PlayerControlView
import com.google.android.exoplayer2.ui.PlayerView
import com.google.android.material.card.MaterialCardView
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Audio files sent in chat (and voice messages, which are .ogg files) show only as a file card in Discord 126.21;
 * newer Discord plays them in the chat.
 *
 * The card becomes newer Discord's player ([CompactPlayer]): a round play button, the name and size over a thin
 * progress bar, or a voice message's waveform (read by [VoiceDetails]), and the time left. With the Layout tab's "Old
 * audio player layout", the card stays and Discord's own media controls go under it instead.
 *
 * Playback goes through Discord's own ExoPlayer setup (`AppMediaPlayer`), which plays Ogg Opus voice messages on every
 * Android version, unlike Android's MediaPlayer. One file plays at a time; it keeps playing while its row is scrolled
 * away. Where each file was left is remembered until the app restarts, so playing another one doesn't lose it, and
 * playback pauses when the app goes to the background unless "Keep playing in the background" is on.
 */
internal class AudioPlayerFix :
    Fix(
        "AudioPlayer",
        "Audio player",
        "Play audio files and voice messages sent in chat right in the chat, like newer Discord: a round play button, " +
            "the time left, and a voice message's waveform. Each file continues where you left it.",
    ) {
    private val showBoth = FixOption(
        "audioPlayerShowPosition",
        "Show position and length",
        "Shows how far along a file is and its length (0:12 / 1:40) instead of only the time left.",
        false,
    )

    private val keepPlaying = FixOption(
        "audioPlayerBackground",
        "Keep playing in the background",
        "Audio goes on when you leave the app. Off, it pauses, like newer Discord.",
        false,
    )

    private val controlsOption = FixOption(
        "audioPlayerNotification",
        "Controls in a notification",
        "While audio plays, a notification lets you pause it and go back or forward, with a seek bar on Android 10 and " +
            "later. Headphone buttons work too.",
        false,
    )

    private val floatingOption = FixOption(
        "audioPlayerFloating",
        "Floating player",
        "While audio plays and its message isn't on screen, a small player floats over the app, like newer Discord. "+
            "Tap it to go to the message, drag it to move it, or drag it off the side to close it.",
        true,
    )

    private val scrollOption = FixOption(
        "audioPlayerScrollTitle",
        "Scroll long names in the floating player",
        "A file name that doesn't fit in the floating player keeps moving along, instead of being cut off.",
        false,
    )

    private val shrinkOption = FixOption(
        "audioPlayerShrinkNames",
        "Smaller text for long names",
        "A long file name gets a bit smaller to fit in the player. The old layout always shows the whole name.",
        false,
    )

    private val hideDownloadOption = FixOption(
        "audioPlayerHideDownload",
        "Hide the download button",
        "Hold the time on a player to download the file instead. That also shows its whole name and copies its link.",
        false,
    )

    private val speedOption = FixOption(
        "audioPlayerSpeed",
        "Speed button on voice messages",
        "Tap it to play voice messages at 1.5, 2 or 0.75 times the speed. It stays like that until Aliucord restarts. " +
            "The old layout doesn't have it.",
        true,
    )

    private val circleOption = FixOption(
        "audioPlayerCircle",
        "Circle on the seek bar",
        "Shows a circle where the file is on its seek bar. The old layout always has one.",
        false,
    )

    private val oldLayoutOption = FixOption(
        OLD_LAYOUT_KEY,
        "Old layout",
        "Shows audio files as their file card with a bigger player bar under it (play button, position, seek bar and " +
            "length), instead of newer Discord's compact player.",
        false,
    )

    /** [oldLayoutOption], read once per start and when it changes rather than on every row bound. */
    @Volatile private var oldLayout = false

    /** [shrinkOption], [hideDownloadOption] and [circleOption], read as [oldLayout] is. */
    private var shrinkNames = false
    private var hideDownload = false
    private var showCircle = false

    /** [speedOption], read as [oldLayout] is. */
    private var speedButton = false
    private val speed by lazy { VoiceSpeed(logger) }

    /** Whether [current] is a voice message that was played from a player with the speed button. */
    private var playingVoice = false

    /** Discord's own download buttons on the audio cards of the old layout, to hide or give back. */
    private val cardDownloads = WeakHashMap<View, Boolean>()

    override val fixOptions
        get() = listOf(
            showBoth,
            keepPlaying,
            controlsOption,
            floatingOption,
            scrollOption,
            shrinkOption,
            hideDownloadOption,
            speedOption,
            circleOption,
            oldLayoutOption,
        )

    private val cardId by lazy { Utils.getResId("chat_list_item_attachment_card", "id") }
    private val nameId by lazy { Utils.getResId("chat_list_item_attachment_name", "id") }
    private val sizeId by lazy { Utils.getResId("chat_list_item_attachment_description", "id") }
    private val downloadId by lazy { Utils.getResId("chat_list_item_attachment_download", "id") }

    private val voice by lazy { VoiceDetails(logger) { id -> ticker.post { if (running) showAgain(id) } } }

    @Volatile private var running = false

    private var player: AppMediaPlayer? = null

    /** AppMediaPlayer needs a video view to prepare; audio has nothing to show, so it's one that's never attached. */
    private var silentView: PlayerView? = null

    /** The file being played (or paused), by its [keyOf]. */
    private var current: String? = null

    /** The old layout's bar showing [current], if one is on screen (Discord's controls can follow only one player). */
    private var shownIn: WeakReference<PlayerBar>? = null

    /**
     * Every newer-layout player in the chat's rows. All of those showing [current] are kept up to date: while Discord
     * redraws a row, the list can hold two views of the same message, and a view left behind froze with a stale
     * position and a play button, so the file seemed to jump back and forth while it played.
     */
    private val compactViews = WeakHashMap<CompactPlayer, Boolean>()

    /** Where each file was left, and each file's length, in ms, for this run of the app, by [keyOf]. */
    private val positions = lru<Long>(200)
    private val lengths = lru<Long>(200)

    /** Voice message lengths from the API, by [keyOf], for files not played yet. */
    private val voiceLengths = lru<Long>(200)

    /** Where [current] was played from, for the floating player. */
    private var playing: PlayedFrom? = null

    /** The floating player was dragged away for [current]: it stays closed until something is played again. */
    private var floatingClosed = false

    /**
     * The file was still playing when its message left the screen, so the floating player took over. A file paused
     * before its message left (like a channel changed after pausing) gets no floating player; once it has one, pausing
     * there keeps it. Reset whenever the file is back on screen.
     */
    private var floatingTookOver = false

    private val floating: FloatingPlayer = FloatingPlayer(object : FloatingPlayer.Actions {
        override fun toggle() {
            val exo = player?.f ?: return
            when (exo.y()) {
                STATE_ENDED -> {
                    exo.h(exo.C(), 0L)
                    exo.u(true)
                }
                else -> {
                    exo.u(!exo.j())
                    if (!exo.j()) rememberCurrent()
                }
            }
            startTicking()
        }

        override fun open() {
            val from = playing ?: return
            try {
                StoreStream.getMessagesLoader().jumpToMessage(from.channelId, from.messageId)
            } catch (e: Throwable) {
                logger.error("Couldn't open the playing file's message", e)
            }
        }

        override fun close() {
            floatingClosed = true
            floating.hide()
            pause()
        }
    })

    /** [current] as the notification shows it, and whether the notification was swiped away while it was paused. */
    private var controlled: MediaControls.Track? = null
    private var controlsClosed = false

    private val controls: MediaControls by lazy {
        MediaControls(logger, object : MediaControls.Actions {
            override fun setPlaying(on: Boolean) = resume(on)

            override fun seekTo(position: Long) = moveTo { position }

            override fun skip(by: Long) = moveTo { it + by }

            override fun dismissed() {
                controlsClosed = true
                pause()
            }
        })
    }

    /** Discord's corner radius for file cards, kept to give back to a reused row that isn't audio anymore. */
    private var cardRadius = -1f

    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refreshPlaying()
            updateFloating()
            if (isPlaying()) ticker.postDelayed(this, TICK_MS)
        }
    }

    /** Activities that are started (on screen); when the last one stops, the app went to the background. */
    private val onScreen = WeakHashMap<Activity, Boolean>()
    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            onScreen[activity] = true
        }

        override fun onActivityStopped(activity: Activity) {
            onScreen.remove(activity)
            if (onScreen.isEmpty() && !activity.isChangingConfigurations && !isOptionOn(keepPlaying)) pause()
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

        override fun onActivityResumed(activity: Activity) {
            if (current != null) ticker.post { updateFloating() }
        }

        override fun onActivityPaused(activity: Activity) {}

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

        override fun onActivityDestroyed(activity: Activity) {}
    }

    override fun start(context: Context) {
        running = true
        if (isOptionOn(controlsOption)) controls.clean()
        PlayTurns.join(this) { pause() }
        readLook()
        voice.start(patcher)
        Utils.appActivity?.takeIf { !it.isFinishing }?.let { onScreen[it] = true }
        (context.applicationContext as? Application)?.registerActivityLifecycleCallbacks(lifecycle)
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                try {
                    val item = call.thisObject as WidgetChatListAdapterItemAttachment
                    bind(item, call.args[1] as AttachmentEntry)
                } catch (e: Throwable) {
                    logger.error("Could not show an audio player", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        running = false
        PlayTurns.leave(this)
        ticker.removeCallbacks(tick)
        (context.applicationContext as? Application)?.unregisterActivityLifecycleCallbacks(lifecycle)
        onScreen.clear()
        shownIn?.get()?.let { showIdle(it) }
        shownIn = null
        for (view in ArrayList(compactViews.keys)) view.show(false, 0f, "")
        compactViews.clear()
        for (button in ArrayList(cardDownloads.keys)) button.visibility = View.VISIBLE
        cardDownloads.clear()
        current = null
        player?.let {
            try {
                it.c()
            } catch (_: Throwable) {
            }
        }
        player = null
        playingVoice = false
        speed.forgetPlayer()
        silentView = null
        positions.clear()
        lengths.clear()
        voiceLengths.clear()
        voice.stop()
        floating.remove()
        controls.hide()
        controlled = null
        controlsClosed = false
        playing = null
        floatingTookOver = false
    }

    /**
     * The options apply as they are: nothing playing is stopped for them. The layout changes on each row as it's
     * bound again, which swaps out the other layout's view.
     */
    override fun onOptionChanged(option: FixOption) {
        readLook()
        for (view in ArrayList(compactViews.keys)) {
            view.setLook(shrinkNames, !hideDownload, showCircle)
            view.showSpeed(speedLabel())
            refresh(view)
        }
        applySpeed()
        for (button in ArrayList(cardDownloads.keys)) button.visibility = if (hideDownload) View.GONE else View.VISIBLE
        updateFloating()
    }

    private fun readLook() {
        oldLayout = isOptionOn(oldLayoutOption)
        shrinkNames = isOptionOn(shrinkOption)
        hideDownload = isOptionOn(hideDownloadOption)
        showCircle = isOptionOn(circleOption)
        speedButton = isOptionOn(speedOption)
    }

    /** What the speed button says, or null without one. */
    private fun speedLabel() = if (speedButton) speed.label else null

    /** Without the button, everything plays at the normal speed. */
    private fun applySpeed() {
        player?.let { speed.apply(it, playingVoice && speedButton) }
    }

    // region binding rows

    private fun bind(item: WidgetChatListAdapterItemAttachment, entry: AttachmentEntry) {
        val row = item.itemView
        val file = entry.attachment
        val card = row.findViewById<ViewGroup>(cardId) ?: return
        val newer = !oldLayout
        // The other layout's view, from before the option changed (rows are reused), goes away.
        AttachmentCardSlots.column(card)?.findViewWithTag<View>(if (newer) SLOT_TAG else NEWER_SLOT_TAG)?.let { hide(it) }
        // Discord's own card contents (icon, name, size, download), which the newer layout shows its own way.
        val details = (card.getChildAt(0) as? ViewGroup)?.getChildAt(0)
        val url = file.f()
        val audio = card.visibility == View.VISIBLE && url != null && isAudioName(file.a() ?: "")
        if (!audio) {
            AttachmentCardSlots.column(card)?.findViewWithTag<View>(if (newer) NEWER_SLOT_TAG else SLOT_TAG)?.let { hide(it) }
            details?.visibility = View.VISIBLE
            roundCard(card, false)
            if (cardDownloads.size > 0) {
                card.findViewById<View>(downloadId)?.let { if (cardDownloads.remove(it) != null) it.visibility = View.VISIBLE }
            }
            return
        }
        // Discord opens the file's link in the browser, which downloads it. A tap beside the player's own buttons is one
        // on the message instead. Discord sets its listener again each time the row is bound, also for other files.
        card.setOnClickListener(null)
        card.isClickable = false
        details?.visibility = if (newer) View.GONE else View.VISIBLE
        roundCard(card, newer)
        if (newer) {
            val view = AttachmentCardSlots.slot(card, NEWER_SLOT_TAG) { CompactPlayer(card.context, compactActions) } ?: return
            val key = keyOf(url!!)
            val shape = voice.toShow(file)
            if (shape != null && shape.seconds > 0) voiceLengths[key] = (shape.seconds * 1000).toLong()
            view.url = url
            view.key = key
            view.fileId = VoiceDetails.idOf(file)
            view.from = playedFrom(entry, if (shape?.levels != null) VOICE_TITLE else file.a())
            view.track = trackOf(item, entry, url)
            view.setLook(shrinkNames, !hideDownload, showCircle)
            view.visibility = View.VISIBLE
            compactViews[view] = true
            view.showFile(
                card.findViewById<TextView>(nameId)?.text,
                card.findViewById<TextView>(sizeId)?.text,
                shape?.levels,
            )
            view.showSpeed(speedLabel())
            refresh(view)
            if (key == current && player != null) startTicking()
            if (key == current) updateFloating()
        } else {
            val bar = AttachmentCardSlots.slot(card, SLOT_TAG) { PlayerBar(card.context) } ?: return
            bar.url = url
            bar.from = playedFrom(entry, file.a())
            bar.track = trackOf(item, entry, url!!)
            bar.visibility = View.VISIBLE
            card.findViewById<View>(downloadId)?.let {
                cardDownloads[it] = true
                it.visibility = if (hideDownload) View.GONE else View.VISIBLE
            }
            if (keyOf(url) == current && player != null) showPlaying(bar) else showIdle(bar)
        }
    }

    /** Binds the rows showing the file with this [id] again, now that its waveform is known. */
    private fun showAgain(id: Long) {
        for (view in ArrayList(compactViews.keys)) {
            if (view == null || view.fileId != id) continue
            var parent: ViewParent? = view.parent
            while (parent != null && parent !is RecyclerView) parent = parent.parent
            val list = parent as? RecyclerView ?: continue
            val at = list.findContainingViewHolder(view)?.adapterPosition ?: continue
            if (at >= 0) list.adapter?.notifyItemChanged(at)
        }
    }

    /** What holding the time shows for this file. It downloads through Discord's own quick download. */
    private fun trackOf(item: WidgetChatListAdapterItemAttachment, entry: AttachmentEntry, url: String): Track {
        val file = entry.attachment
        val name = file.a() ?: ""
        val events = item.adapter.eventHandler
        return Track(if (voice.of(file)?.levels != null) VOICE_TITLE else name, url) {
            events.onQuickDownloadClicked(Uri.parse(url), name)
        }
    }

    private fun showTrack(view: View, track: Track?) {
        if (track == null) return
        var context: Context? = view.context
        while (context is ContextWrapper && context !is FragmentActivity) context = context.baseContext
        val screen = context as? FragmentActivity ?: return
        TrackSheet(track).show(screen.supportFragmentManager, "FixesTrack")
    }

    private fun hide(view: View) {
        when (view) {
            is CompactPlayer -> {
                compactViews.remove(view)
                view.url = null
                view.key = null
                view.fileId = 0L
                view.track = null
            }
            is PlayerBar -> {
                if (shownIn?.get() === view) {
                    showIdle(view)
                    shownIn = null
                }
                view.url = null
                view.track = null
            }
        }
        view.visibility = View.GONE
    }

    /** The newer layout's card is rounder, like newer Discord's; other cards keep Discord's corners. */
    private fun roundCard(card: ViewGroup, round: Boolean) {
        val material = card as? MaterialCardView ?: return
        val rounder = ThemeUi.dp(card.context, ROUND_DP).toFloat()
        if (cardRadius < 0f && material.radius != rounder) cardRadius = material.radius
        val wanted = if (round) rounder else cardRadius
        if (wanted >= 0f && material.radius != wanted) material.radius = wanted
    }

    // endregion

    // region playback

    /** Starts [url] where it was left (or from the start), in place of whatever was playing. */
    private fun play(url: String, context: Context, from: PlayedFrom?, isVoice: Boolean = false): Boolean {
        if (!running) return false
        // The player and its view outlive the screen they were first made from (the floating player goes with you),
        // so they're made from the app's context: a screen's would keep that screen alive after Discord remade it.
        val app = context.applicationContext ?: context
        val appPlayer = player ?: createPlayer(app) ?: run {
            Utils.showToast("Couldn't start the audio player")
            return false
        }
        player = appPlayer
        PlayTurns.start(this)
        rememberCurrent()
        val view = silentView ?: PlayerView(themedApp(app, context), null).also { silentView = it }
        val key = keyOf(url)
        current = key
        playing = from
        controlled = null
        floatingClosed = false
        floatingTookOver = false
        try {
            appPlayer.a(MediaSource(Uri.parse(url), FEATURE_TAG, MediaType.VIDEO), true, false, positions[key] ?: 0L, view, null)
            appPlayer.d(1f)
            playingVoice = isVoice
            applySpeed()
        } catch (e: Throwable) {
            logger.error("Couldn't play $url", e)
            current = null
            Utils.showToast("Couldn't play this file")
            return false
        }
        return true
    }

    /**
     * [app] with a copy of [screen]'s theme. The app's own context has the phone's default theme, not Discord's, so
     * the player view's controls (text styled with Discord's theme colors) fail to inflate from it on some phones.
     * `setTo` copies the theme's values, so nothing here holds the screen.
     */
    private fun themedApp(app: Context, screen: Context): Context {
        if (app === screen) return app
        return ContextThemeWrapper(app, 0).also { it.theme.setTo(screen.theme) }
    }

    /** Keeps where [current] is (or forgets it, if it played to the end) before another file takes the player. */
    private fun rememberCurrent() {
        val url = current ?: return
        val exo = player?.f ?: return
        try {
            val length = exo.J()
            if (length > 0) lengths[url] = length
            if (exo.y() == STATE_ENDED) positions.remove(url) else exo.w().takeIf { it > 0 }?.let { positions[url] = it }
        } catch (_: Throwable) {
        }
    }

    private fun isPlaying(): Boolean {
        val exo = player?.f ?: return false
        return try {
            val state = exo.y()
            exo.j() && state != STATE_IDLE && state != STATE_ENDED
        } catch (_: Throwable) {
            false
        }
    }

    private fun pause() {
        val exo = player?.f ?: return
        try {
            if (exo.j()) exo.u(false)
        } catch (_: Throwable) {
        }
        rememberCurrent()
        refreshPlaying()
        updateFloating()
    }

    /** Plays [current] on, or pauses it, from the notification or headphones. */
    private fun resume(on: Boolean) {
        val exo = player?.f ?: return
        if (!on) {
            pause()
            return
        }
        if (exo.j()) return
        exo.u(true)
        PlayTurns.start(this)
        startTicking()
    }

    /** Moves [current] to what [change] makes of its position, from the notification or headphones. */
    private fun moveTo(change: (Long) -> Long) {
        val key = current ?: return
        val exo = player?.f ?: return
        val length = exo.J().takeIf { it > 0 } ?: lengthOf(key)
        val wanted = Math.max(0L, change(exo.w()))
        exo.h(exo.C(), if (length > 0) Math.min(wanted, length) else wanted)
        controls.positionChanged()
        startTicking()
    }

    /** Keeps the notification's controls up to date while a file plays or is paused. Runs with each tick, like the floating player. */
    private fun updateControls() {
        val key = current
        val exo = player?.f
        val from = playing
        if (!running || key == null || exo == null || from == null || !isOptionOn(controlsOption)) {
            controls.hide()
            return
        }
        val state = try {
            exo.y()
        } catch (_: Throwable) {
            STATE_IDLE
        }
        val on = exo.j()
        if (on) controlsClosed = false
        if (state == STATE_IDLE || state == STATE_ENDED || controlsClosed) {
            controls.hide()
            return
        }
        val track = controlled ?: MediaControls.Track(from.title, placeOf(from), from.channelId, guildOf(from), from.messageId)
            .also { controlled = it }
        val length = exo.J().takeIf { it > 0 } ?: lengthOf(key)
        controls.show(track, on, state == STATE_BUFFERING, exo.w(), length, speed.applied)
    }

    private fun guildOf(from: PlayedFrom): Long = try {
        StoreStream.getChannels().getChannel(from.channelId)?.let { ChannelWrapper(it).guildId } ?: 0L
    } catch (_: Throwable) {
        0L
    }

    /** `AppMediaPlayerFactory.create(Context)`, obfuscated as `b.a.p.i.a`. */
    private fun createPlayer(context: Context): AppMediaPlayer? = try {
        Class.forName("b.a.p.i").getMethod("a", Context::class.java).invoke(null, context) as? AppMediaPlayer
    } catch (e: Throwable) {
        logger.error("Couldn't make a player", e)
        null
    }

    private fun lengthOf(key: String): Long = lengths[key] ?: voiceLengths[key] ?: 0L

    /**
     * A file's link without its query: Discord signs attachment links (`?ex=...&is=...&hm=...`) and signs them again
     * when a message is loaded again, so the same file can be drawn with another link while it plays.
     */
    private fun keyOf(url: String): String {
        val query = url.indexOf('?')
        return if (query < 0) url else url.substring(0, query)
    }

    // endregion

    // region newer layout

    private val compactActions = object : CompactPlayer.Actions {
        override fun toggle(player: CompactPlayer) {
            val url = player.url ?: return
            val exo = this@AudioPlayerFix.player?.f
            if (player.key != current || exo == null || exo.y() == STATE_IDLE) {
                val before = current
                if (!play(url, player.context, player.from, player.isVoice)) return
                // The old layout's bar that had the controls lets go of them.
                shownIn?.get()?.let { showIdle(it) }
                // The file that was playing before shows where it was left.
                if (before != null && before != current) refreshAll()
            } else if (exo.y() == STATE_ENDED) {
                exo.h(exo.C(), 0L)
                exo.u(true)
            } else {
                exo.u(!exo.j())
                if (!exo.j()) rememberCurrent()
            }
            // Played again from its message: a floating player closed earlier (its X, or dragged away) may show again,
            // like when another file starts. It still only shows once the message is left while it plays.
            if (exo != null && exo.j()) {
                floatingClosed = false
                PlayTurns.start(this@AudioPlayerFix)
            }
            startTicking()
        }

        override fun seek(player: CompactPlayer, fraction: Float) {
            val key = player.key ?: return
            val exo = this@AudioPlayerFix.player?.f
            if (key == current && exo != null) {
                val length = exo.J().takeIf { it > 0 } ?: lengthOf(key)
                if (length <= 0) return
                exo.h(exo.C(), (length * fraction).toLong())
                startTicking()
            } else {
                // Not playing: it starts from there when played.
                val length = lengthOf(key)
                if (length <= 0) return
                positions[key] = (length * fraction).toLong()
                refreshAll()
            }
        }

        override fun download(player: CompactPlayer) {
            ((player.parent as? ViewGroup)?.parent as? View)?.findViewById<View>(downloadId)?.performClick()
        }

        override fun details(player: CompactPlayer) = showTrack(player, player.track)

        override fun speed(player: CompactPlayer) {
            speed.next()
            for (view in ArrayList(compactViews.keys)) view.showSpeed(speedLabel())
            applySpeed()
        }
    }

    private fun startTicking() {
        ticker.removeCallbacks(tick)
        ticker.post(tick)
    }

    /**
     * Redraws every player on screen showing [current]. False when no row holds one anymore (the chat was left), so
     * the ticking can stop; a row scrolled just out of view can come back without being bound again, so it counts.
     */
    private fun refreshPlaying(): Boolean {
        val key = current ?: return false
        var any = false
        for (view in ArrayList(compactViews.keys)) {
            if (view.key != key) continue
            any = true
            if (view.isAttachedToWindow) refresh(view)
        }
        return any
    }

    // region floating player

    /** Where a row's file was sent, with the title the floating player shows for it. */
    private fun playedFrom(entry: AttachmentEntry, title: String?): PlayedFrom? = try {
        val message = entry.message
        PlayedFrom(message.channelId, message.id, title ?: "")
    } catch (_: Throwable) {
        null
    }

    /** "#channel" for a server channel, the name for a DM or group. Looked up once per file played. */
    private fun placeOf(from: PlayedFrom): String {
        from.place?.let { return it }
        val place = try {
            val channel = StoreStream.getChannels().getChannel(from.channelId)
            if (channel == null) {
                ""
            } else {
                val name = ChannelUtils.c(channel) ?: ""
                if (ChannelWrapper(channel).guildId != 0L && name.isNotEmpty()) "#$name" else name
            }
        } catch (_: Throwable) {
            ""
        }
        from.place = place
        return place
    }

    /**
     * Shows the floating player over the screen in front while a file is playing (or paused) and none of its views is
     * on screen; hides it otherwise. Runs with each tick while playing, and when anything about that changes, so the
     * notification is kept up to date from here too.
     */
    private fun updateFloating() {
        updateControls()
        val key = current
        val exo = player?.f
        val from = playing
        if (!running || key == null || exo == null || from == null || floatingClosed || !isOptionOn(floatingOption) || onScreen.isEmpty()) {
            floating.hide()
            return
        }
        val state = try {
            exo.y()
        } catch (_: Throwable) {
            STATE_IDLE
        }
        val screen = OpenActivities.front()
        val inChat = screen != null && fileOnScreen(key, screen)
        if (inChat) floatingTookOver = false
        if (state == STATE_IDLE || state == STATE_ENDED || screen == null || inChat) {
            floating.hide()
            return
        }
        if (!floatingTookOver) {
            if (!exo.j()) {
                floating.hide()
                return
            }
            floatingTookOver = true
        }
        val length = exo.J().takeIf { it > 0 } ?: lengthOf(key)
        val fraction = if (length > 0) Math.max(0f, Math.min(1f, exo.w().toFloat() / length)) else 0f
        floating.show(screen, from.title, placeOf(from), exo.j(), fraction, isOptionOn(scrollOption))
    }

    /** Whether a view of the playing file is on [screen], visible: then the floating player isn't needed. */
    private fun fileOnScreen(key: String, screen: Activity): Boolean {
        val decor = screen.window?.decorView ?: return false
        for (view in compactViews.keys) {
            if (view.key == key && visibleOn(view, decor)) return true
        }
        val bar = shownIn?.get()
        return bar != null && visibleOn(bar, decor)
    }

    private fun visibleOn(view: View, decor: View): Boolean =
        view.isAttachedToWindow && view.isShown && view.rootView === decor && view.getGlobalVisibleRect(visibleArea)

    private val visibleArea = Rect()

    // endregion

    private fun refreshAll() {
        for (view in ArrayList(compactViews.keys)) refresh(view)
    }

    /** Draws [view]'s file as it is now: playing or not, how far along, and the time. */
    private fun refresh(view: CompactPlayer) {
        val url = view.key ?: return
        val exo = player?.f
        var playing = false
        var position: Long
        var length = lengthOf(url)
        if (url == current && exo != null) {
            val state = try {
                exo.y()
            } catch (_: Throwable) {
                STATE_IDLE
            }
            exo.J().takeIf { it > 0 }?.let {
                length = it
                lengths[url] = it
            }
            if (state == STATE_ENDED) {
                // Played to the end: back to the start, like newer Discord.
                positions.remove(url)
                position = 0L
            } else {
                position = exo.w()
                playing = exo.j() && state != STATE_IDLE
            }
        } else {
            position = positions[url] ?: 0L
        }
        val fraction = if (length > 0) Math.max(0f, Math.min(1f, position.toFloat() / length)) else 0f
        view.show(playing, fraction, timeText(position, length))
    }

    /** Newer Discord's countdown (the time left), or "position / length" with the option on. */
    private fun timeText(position: Long, length: Long): String {
        if (isOptionOn(showBoth)) return if (length > 0) "${clock(position)} / ${clock(length)}" else clock(position)
        if (length <= 0) return if (position > 0) clock(position) else "-:--"
        return clock(if (position > 0) Math.max(0L, length - position) else length)
    }

    private fun clock(ms: Long): String {
        val seconds = (ms + 500) / 1000
        val minutes = seconds / 60
        val rest = seconds % 60
        return if (minutes >= 60) {
            "${minutes / 60}:${pad(minutes % 60)}:${pad(rest)}"
        } else {
            "$minutes:${pad(rest)}"
        }
    }

    private fun pad(value: Long) = if (value < 10) "0$value" else value.toString()

    // endregion

    // region old layout

    /** [bar] takes over the controls of what's playing (from the view that had them, which goes idle). */
    private fun showPlaying(bar: PlayerBar) {
        val previous = shownIn?.get()
        if (previous is PlayerBar && previous !== bar) showIdle(previous)
        // Shown before it gets the player: the controls only pick play or pause (and update the rest) while they're
        // visible and attached, so given the player while hidden, both icons showed on top of each other until the
        // audio started playing.
        bar.controls.visibility = View.VISIBLE
        bar.idle.visibility = View.GONE
        bar.controls.setPlayer(player?.f)
        bar.controls.j()
        // A row being drawn again (scrolled back) isn't attached yet: once more when it is.
        bar.controls.post { if (shownIn?.get() === bar) bar.controls.j() }
        shownIn = WeakReference(bar)
    }

    /** [bar] stops showing playback (which goes on) and shows a play button and its file's length, if known. */
    private fun showIdle(bar: PlayerBar) {
        if (shownIn?.get() === bar) {
            rememberCurrent()
            shownIn = null
        }
        bar.controls.setPlayer(null)
        bar.controls.visibility = View.GONE
        bar.idle.visibility = View.VISIBLE
        val key = bar.url?.let { keyOf(it) }
        val length = key?.let { lengthOf(it) } ?: 0L
        bar.idle.findViewById<TextView>(Utils.getResId("exo_duration", "id"))?.text = if (length > 0) clock(length) else "--:--"
        bar.idle.findViewById<TextView>(Utils.getResId("exo_position", "id"))?.text = clock(key?.let { positions[it] } ?: 0L)
    }

    /**
     * The bar under an audio file's card in the old layout: an idle copy of Discord's control layout (tap to play),
     * and the live controls, one of them shown. While a drag starts on the seek bar, the chat's panels and list don't
     * take it.
     */
    private inner class PlayerBar(context: Context) : LinearLayout(context) {
        var url: String? = null
        var from: PlayedFrom? = null
        var track: Track? = null
        val controls = PlayerControlView(context, null)
        val idle: View

        private var seeking = false

        init {
            orientation = VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val stack = FrameLayout(context)
            addView(stack, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            controls.setShowTimeoutMs(0)
            restyle(controls.getChildAt(0))
            stack.addView(controls, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            controls.visibility = View.GONE

            idle = LayoutInflater.from(context).inflate(Utils.getResId("exo_player_control_view", "layout"), stack, false)
            restyle(idle)
            idle.findViewById<View>(Utils.getResId("exo_pause", "id"))?.visibility = View.GONE
            idle.findViewById<DefaultTimeBar>(Utils.getResId("exo_progress", "id"))?.isEnabled = false
            val start = View.OnClickListener {
                val file = url ?: return@OnClickListener
                if (play(file, context, from)) {
                    showPlaying(this)
                    startTicking()
                    // A newer-layout player of the file that was playing shows where it was left.
                    refreshAll()
                }
            }
            idle.findViewById<View>(Utils.getResId("exo_play", "id"))?.setOnClickListener(start)
            (idle as? ViewGroup)?.getChildAt(0)?.setOnClickListener(start)
            val hold = View.OnLongClickListener {
                showTrack(this, track)
                true
            }
            for (name in arrayOf("exo_position", "exo_duration")) {
                val id = Utils.getResId(name, "id")
                controls.findViewById<View>(id)?.setOnLongClickListener(hold)
                // One that can be held takes taps too, so it plays the file like the rest of the bar.
                idle.findViewById<View>(id)?.apply {
                    setOnLongClickListener(hold)
                    setOnClickListener(start)
                }
            }
            stack.addView(idle, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) seeking = onSeekBar(event)
            if (seeking) {
                val done = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
                keepTouch(!done)
                if (done) seeking = false
            }
            val taken = super.dispatchTouchEvent(event)
            // Discord's controls play and pause on their own, right after this. The floating player and the notification
            // have to know, and nothing ticks while it's paused.
            if (event.actionMasked == MotionEvent.ACTION_UP && shownIn?.get() === this) startTicking()
            return taken
        }

        private fun onSeekBar(event: MotionEvent): Boolean {
            if (controls.visibility != View.VISIBLE) return false
            val bar = controls.findViewById<View>(Utils.getResId("exo_progress", "id")) ?: return false
            val where = IntArray(2)
            bar.getLocationOnScreen(where)
            val slack = ThemeUi.dp(context, 12)
            return event.rawX >= where[0] && event.rawX <= where[0] + bar.width &&
                event.rawY >= where[1] - slack && event.rawY <= where[1] + bar.height + slack
        }

        /** Some of Discord's containers don't pass a disallow-intercept up, so it's asked of every ancestor. */
        private fun keepTouch(keep: Boolean) {
            var ancestor: ViewParent? = parent
            while (ancestor != null) {
                ancestor.requestDisallowInterceptTouchEvent(keep)
                ancestor = ancestor.parent
            }
        }
    }

    /**
     * Fits Discord's control layout (made for over a video: a dark translucent bar, white text, pinned to the bottom of
     * a full-height frame) into the card: no background, the theme's text and icon colors, only as tall as its row.
     */
    private fun restyle(root: View?) {
        val layout = root as? RelativeLayout ?: return
        val context = layout.context
        layout.layoutParams = (layout.layoutParams ?: ViewGroup.LayoutParams(0, 0)).apply {
            width = ViewGroup.LayoutParams.MATCH_PARENT
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        val row = layout.getChildAt(0) ?: return
        (row.layoutParams as? RelativeLayout.LayoutParams)?.removeRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
        row.background = null
        val pad = ThemeUi.dp(context, 8)
        row.setPadding(pad, 0, pad, pad)

        val text = ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY)
        val icon = ColorStateList.valueOf(ThemeUi.color(context, "colorInteractiveNormal", Color.LTGRAY))
        for (name in arrayOf("exo_position", "exo_duration")) {
            layout.findViewById<TextView>(Utils.getResId(name, "id"))?.setTextColor(text)
        }
        for (name in arrayOf("exo_play", "exo_pause")) {
            layout.findViewById<ImageView>(Utils.getResId(name, "id"))?.imageTintList = icon
        }
        layout.findViewById<DefaultTimeBar>(Utils.getResId("exo_progress", "id"))?.apply {
            val brand = ThemeUi.color(context, "color_brand", Color.rgb(88, 101, 242))
            val track = ThemeUi.color(context, "primary_500", Color.GRAY)
            setPlayedColor(brand)
            setScrubberColor(brand)
            setBufferedColor(Color.argb(160, Color.red(track), Color.green(track), Color.blue(track)))
            setUnplayedColor(Color.argb(90, Color.red(track), Color.green(track), Color.blue(track)))
        }
    }

    // endregion

    private fun isAudioName(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        return dot >= 0 && AUDIO_EXTENSIONS.contains(name.substring(dot + 1).lowercase())
    }

    private companion object {
        /** The saved key of [oldLayoutOption] (it was this option before, then the "Old audio player layout" fix). */
        const val OLD_LAYOUT_KEY = "audioPlayerOldLayout"
        const val SLOT_TAG = "fixes.audioPlayer"
        const val NEWER_SLOT_TAG = "fixes.audioPlayerNewer"
        const val FEATURE_TAG = "FixesAudioPlayer"
        const val TICK_MS = 250L
        const val ROUND_DP = 24
        const val VOICE_TITLE = "Voice message"

        /** ExoPlayer's playback states (`Player.STATE_IDLE`, `STATE_BUFFERING`, `STATE_ENDED`). */
        const val STATE_IDLE = 1
        const val STATE_BUFFERING = 2
        const val STATE_ENDED = 4

        val AUDIO_EXTENSIONS = hashSetOf("mp3", "ogg", "oga", "opus", "wav", "m4a", "m4b", "aac", "flac", "mka", "weba", "amr")

        fun <V> lru(limit: Int): MutableMap<String, V> = object : LinkedHashMap<String, V>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?) = size > limit
        }
    }
}

/** The message a file was played from, and the title the floating player shows for it. */
internal class PlayedFrom(val channelId: Long, val messageId: Long, val title: String) {
    /** "#channel" or the DM's name, once looked up. */
    var place: String? = null
}
