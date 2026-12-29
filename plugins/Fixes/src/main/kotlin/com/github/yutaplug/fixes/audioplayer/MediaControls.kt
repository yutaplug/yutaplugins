package com.github.yutaplug.fixes.audioplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.aliucord.Logger
import com.aliucord.Utils
import com.discord.utilities.intent.IntentUtils

/**
 * Android's media controls for the file that plays: a notification to pause it, move along in it and go to its message,
 * which also makes headphone buttons work. Only Android 10 and later draw a seek bar there; all have buttons to go 10
 * seconds back and forward.
 *
 * A plugin can't declare a service, so it's a plain notification that lives as long as Discord does. It can always be
 * swiped away, or one left behind when Android closed Discord would stay stuck. Main thread only.
 */
internal class MediaControls(private val logger: Logger, private val actions: Actions) {
    interface Actions {
        fun setPlaying(on: Boolean)

        fun seekTo(position: Long)

        fun skip(by: Long)

        /** The notification was swiped away. */
        fun dismissed()
    }

    /** What plays now, as the notification shows it. */
    class Track(val title: String, val place: String, val channelId: Long, val guildId: Long, val messageId: Long)

    private val context get() = Utils.appContext
    private val notifications get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private var session: MediaSession? = null
    private var receiver: BroadcastReceiver? = null

    // What was last handed to Android, to only do that again when it changed.
    private var track: Track? = null
    private var length = 0L
    private var playing = false
    private var buffering = false
    private var speed = 1f
    private var position = 0L
    private var positionAt = 0L

    /** Takes away what an earlier run left behind. */
    fun clean() {
        try {
            notifications.cancel(TAG, ID)
        } catch (_: Throwable) {
        }
    }

    /** Called several times a second while a file plays, so it returns early when Android already knows all this. */
    fun show(track: Track, playing: Boolean, buffering: Boolean, position: Long, length: Long, speed: Float) {
        try {
            val session = session ?: open()
            val newFile = track !== this.track || length != this.length
            val newState = playing != this.playing
            val now = SystemClock.elapsedRealtime()
            val expected = if (this.playing && !this.buffering) {
                this.position + ((now - positionAt) * this.speed).toLong()
            } else {
                this.position
            }
            val moved = Math.abs(position - expected) > DRIFT_MS || positionAt == 0L
            if (!newFile && !newState && !moved && buffering == this.buffering && speed == this.speed) return
            this.track = track
            this.length = length
            this.playing = playing
            this.buffering = buffering
            this.speed = speed
            this.position = position
            positionAt = now
            if (newFile) {
                session.setMetadata(
                    MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, track.title)
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, track.place)
                        // Below 0 means unknown: no seek bar.
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, if (length > 0) length else -1L)
                        .build(),
                )
            }
            session.setPlaybackState(state())
            if (newFile || newState) notifications.notify(TAG, ID, notification(session, track))
        } catch (e: Throwable) {
            logger.error("Couldn't show the audio player's notification", e)
        }
    }

    /** The position was changed by hand: Android is told the new one at the next [show], however close it is. */
    fun positionChanged() {
        positionAt = 0L
    }

    fun hide() {
        val session = session ?: return
        this.session = null
        track = null
        length = 0L
        playing = false
        positionAt = 0L
        clean()
        receiver?.let {
            try {
                context.unregisterReceiver(it)
            } catch (_: Throwable) {
            }
        }
        receiver = null
        try {
            session.release()
        } catch (_: Throwable) {
        }
    }

    private fun open(): MediaSession {
        val session = MediaSession(context, "FixesAudioPlayer")
        this.session = session
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = actions.setPlaying(true)

            override fun onPause() = actions.setPlaying(false)

            override fun onStop() = actions.setPlaying(false)

            override fun onSeekTo(pos: Long) = actions.seekTo(pos)

            override fun onRewind() = actions.skip(-SKIP_MS)

            override fun onFastForward() = actions.skip(SKIP_MS)

            override fun onCustomAction(action: String, extras: Bundle?) = run(action)
        }, Utils.mainThread)
        session.isActive = true

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = run(intent.action)
        }
        val filter = IntentFilter()
        for (action in arrayOf(BACK, PLAY, PAUSE, FORWARD, DISMISS)) filter.addAction(action)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            // Other apps could send these too, but all they could do is pause or play the file.
            context.registerReceiver(receiver, filter)
        }
        this.receiver = receiver
        return session
    }

    private fun run(action: String?) {
        when (action) {
            BACK -> actions.skip(-SKIP_MS)
            PLAY -> actions.setPlaying(true)
            PAUSE -> actions.setPlaying(false)
            FORWARD -> actions.skip(SKIP_MS)
            DISMISS -> actions.dismissed()
        }
    }

    private fun state(): PlaybackState {
        val can = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD or
            PlaybackState.ACTION_STOP
        val now = when {
            !playing -> PlaybackState.STATE_PAUSED
            buffering -> PlaybackState.STATE_BUFFERING
            else -> PlaybackState.STATE_PLAYING
        }
        return PlaybackState.Builder()
            .setActions(can)
            .setState(now, position, if (now == PlaybackState.STATE_PLAYING) speed else 0f, positionAt)
            // Android 13 and later draw the buttons from here instead of the notification's.
            .addCustomAction(BACK, BACK_LABEL, icon(BACK_ICON))
            .addCustomAction(FORWARD, FORWARD_LABEL, icon(FORWARD_ICON))
            .build()
    }

    private fun notification(session: MediaSession, track: Track): Notification {
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "Audio player", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Controls for the audio file or voice message that's playing"
                    setShowBadge(false)
                },
            )
            Notification.Builder(context, CHANNEL)
        } else {
            Notification.Builder(context).setPriority(Notification.PRIORITY_LOW)
        }
        val message = IntentUtils.RouteBuilders.selectChannel(track.channelId, track.guildId, track.messageId)
            .setPackage(context.packageName)
        return builder
            .setSmallIcon(icon("exo_ic_audiotrack"))
            .setContentTitle(track.title)
            .setContentText(track.place)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(context, ID, message, flags()))
            .setDeleteIntent(tap(DISMISS))
            .addAction(button(BACK_ICON, BACK_LABEL, BACK))
            .addAction(if (playing) button("exo_icon_pause", "Pause", PAUSE) else button("exo_icon_play", "Play", PLAY))
            .addAction(button(FORWARD_ICON, FORWARD_LABEL, FORWARD))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    @Suppress("DEPRECATION")
    private fun button(icon: String, label: String, action: String) =
        Notification.Action.Builder(icon(icon), label, tap(action)).build()

    private fun tap(action: String) =
        PendingIntent.getBroadcast(context, ID, Intent(action).setPackage(context.packageName), flags())

    private fun flags() =
        PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0

    private fun icon(name: String) = Utils.getResId(name, "drawable")

    private companion object {
        const val CHANNEL = "fixes_audio_player"
        const val TAG = "FixesAudioPlayer"
        const val ID = 0xA0D10
        const val SKIP_MS = 10_000L

        /** How far off Android's own count of the position may be before it's told again. */
        const val DRIFT_MS = 1_500L

        const val BACK = "com.github.yutaplug.fixes.AUDIO_BACK"
        const val PLAY = "com.github.yutaplug.fixes.AUDIO_PLAY"
        const val PAUSE = "com.github.yutaplug.fixes.AUDIO_PAUSE"
        const val FORWARD = "com.github.yutaplug.fixes.AUDIO_FORWARD"
        const val DISMISS = "com.github.yutaplug.fixes.AUDIO_DISMISS"
        const val BACK_ICON = "exo_icon_rewind"
        const val FORWARD_ICON = "exo_icon_fastforward"
        const val BACK_LABEL = "Back 10 seconds"
        const val FORWARD_LABEL = "Forward 10 seconds"
    }
}
