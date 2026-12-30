package com.github.yutaplug.fixes.embedplayer

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import com.aliucord.Logger
import com.aliucord.Utils
import java.io.IOException
import java.lang.ref.WeakReference

/** One embed being played: what it is, what its site gave for it, and what was picked for it. */
internal class Playback(
    /** Which embed it is, so that a row made again for the same message goes on showing it. */
    val key: String,
    val link: ServiceLink,
    val channelId: Long,
    val messageId: Long,
    val title: String,
) {
    var stream: PlayableStream? = null
    var songs: List<Song> = emptyList()
    var songIndex = 0

    /** Null while the stream picks the quality itself. */
    var version: Version? = null
    var speed = 1f
    var track: CaptionTrack? = null
    var captions: Captions? = null
    var loading = true

    /** Why it doesn't play, or null. */
    var problem: String? = null
    var width = 0
    var height = 0
    var hasPicture = false
    var ended = false

    /** Whether its links were already asked for again after they stopped working. */
    var renewed = false

    /** Where to go on once the new links are there, or null. */
    var resumeAt: Long? = null

    /** Where the site stopped giving the rest, to go on from there on the site itself. */
    var refusedAt = 0L

    /** Whether a song's floating player was closed. */
    var floatingClosed = false
}

/** Something that shows what's being played: a video's player, or the bar under a song's embed. */
internal interface PlaybackView {
    /** Something changed: loaded, paused, another quality... */
    fun refresh()

    /** Some time passed. */
    fun progress()
}

/** What the sites gave for the last links, so that playing one again doesn't ask for it again. Used from any thread. */
internal class SiteAnswers {
    private class Kept(val result: Resolved, val at: Long)

    private val kept = object : LinkedHashMap<String, Kept>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>?) = size > 12
    }

    @Synchronized
    fun of(link: ServiceLink): Resolved? = kept[keyOf(link)]?.takeIf { System.currentTimeMillis() - it.at < KEEP_MS }?.result

    @Synchronized
    fun keep(link: ServiceLink, result: Resolved) {
        kept[keyOf(link)] = Kept(result, System.currentTimeMillis())
    }

    @Synchronized
    fun clear() = kept.clear()

    private fun keyOf(link: ServiceLink) = "${link.service} ${link.kind} ${link.id}"

    private companion object {
        /** Their links last at least an hour. */
        const val KEEP_MS = 20 * 60 * 1000L
    }
}

/**
 * Plays one embed's stream with Media3's player: Discord's own ExoPlayer has no HLS and can't join separate picture
 * and sound. Each embed gets a new one from [EmbedPlayers]. It's made from the app's context; the views it shows are
 * only held weakly, or until they leave the screen ([hide]).
 */
internal class StreamPlayer(
    private val context: Context,
    private val logger: Logger,
    private val answers: SiteAnswers,
    private val host: Host,
) {
    interface Host {
        /** The quality to start with ([PlayableStream.AUTO] for automatic). */
        fun defaultSide(): Int

        /** Whether other embeds may play next to this one: each gets less memory then. */
        fun several(): Boolean

        /** Whether this player makes other apps pause by itself. Several do that together, with [SharedFocus]. */
        fun pausesOtherApps(): Boolean

        /** It's about to play, so what shouldn't play next to it pauses. */
        fun onStarts()

        /** [playback] stopped, so its embed goes back to how it was. */
        fun onStopped(player: StreamPlayer, playback: Playback)

        fun onEnded(player: StreamPlayer, playback: Playback)

        /** It started, paused, stopped, loaded... */
        fun onChanged()

        /** Also called with each tick, to show the floating player. */
        fun onProgress()
    }

    private val handler = Handler(Looper.getMainLooper())
    private var exo: ExoPlayer? = null
    var playback: Playback? = null
        private set

    private var inline = WeakReference<PlaybackView>(null)
    private var full = WeakReference<PlaybackView>(null)

    // region views

    fun showIn(view: PlaybackView) {
        inline = WeakReference(view)
        if (full.get() == null) takeSurface(view)
        view.refresh()
    }

    fun showFullscreen(view: PlaybackView) {
        full = WeakReference(view)
        takeSurface(view)
        view.refresh()
    }

    /** Back from fullscreen: to the embed, or stopped when that's gone. */
    fun leaveFullscreen() {
        val view = full.get() ?: return
        clearSurface(view)
        full = WeakReference(null)
        val embed = inline.get()
        if (embed == null) {
            stop()
        } else {
            takeSurface(embed)
            embed.refresh()
        }
    }

    val isFullscreen: Boolean get() = full.get() != null

    /** [view] left the screen. A video stops, unless a new row for the same message takes it over right away. */
    fun hide(view: PlaybackView) {
        clearSurface(view)
        if (inline.get() !== view) return
        inline = WeakReference(null)
        val left = playback ?: return
        if (left.link.service.audio) return
        handler.postDelayed({
            if (playback === left && inline.get() == null && full.get() == null) stop()
        }, 300)
    }

    private fun takeSurface(view: PlaybackView) {
        val stage = view as? VideoStage ?: return
        exo?.setVideoTextureView(stage.picture)
    }

    private fun clearSurface(view: PlaybackView) {
        val stage = view as? VideoStage ?: return
        exo?.clearVideoTextureView(stage.picture)
    }

    private fun refresh() {
        inline.get()?.refresh()
        full.get()?.refresh()
        host.onChanged()
        host.onProgress()
    }

    // endregion

    // region state

    val isPlaying: Boolean get() = exo?.isPlaying == true
    val wantsToPlay: Boolean
        get() {
            val now = playback ?: return false
            return exo?.playWhenReady == true && !now.ended && now.problem == null
        }
    val isWaiting: Boolean
        get() {
            val now = playback ?: return false
            return now.problem == null && (now.loading || exo?.playbackState == Player.STATE_BUFFERING)
        }
    val position: Long get() = Math.max(0L, exo?.currentPosition ?: 0L)
    val buffered: Long get() = Math.max(0L, exo?.bufferedPosition ?: 0L)
    val length: Long get() = exo?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L

    // endregion

    // region controls

    fun start(next: Playback) {
        stop()
        host.onStarts()
        playback = next
        load(next, false)
    }

    /** Asks the site again after a [Playback.problem], and goes on from where it stopped. */
    fun retry() {
        val now = playback ?: return
        if (now.problem == null) return
        now.renewed = false
        now.resumeAt = Math.max(now.refusedAt, position).takeIf { it > 0 }
        now.refusedAt = 0L
        host.onStarts()
        if (now.songs.isEmpty()) load(now, true) else playSong(now.songIndex)
    }

    fun toggle() {
        val now = playback ?: return
        val player = exo ?: return
        if (now.ended) {
            now.ended = false
            if (now.songs.isNotEmpty()) {
                playSong(0)
                return
            }
            player.seekTo(0)
            host.onStarts()
            player.play()
        } else if (player.playWhenReady) {
            player.pause()
        } else {
            host.onStarts()
            player.play()
        }
        refresh()
    }

    fun pause() {
        exo?.pause()
    }

    /** Plays on after something short paused it. */
    fun resume() {
        exo?.play()
    }

    /** Quieter while another app has something short to say, like a direction. */
    fun setQuiet(quiet: Boolean) {
        exo?.volume = if (quiet) 0.2f else 1f
    }

    fun seekTo(position: Long) {
        playback?.ended = false
        exo?.seekTo(position)
        refresh()
    }

    fun setSpeed(speed: Float) {
        playback?.speed = speed
        exo?.playbackParameters = PlaybackParameters(speed)
        refresh()
    }

    /** Null for automatic. Goes on where it was. */
    fun setVersion(version: Version?) {
        val now = playback ?: return
        val stream = now.stream ?: return
        now.version = version
        if (stream.hls != null) {
            limitSize(version)
        } else {
            val at = position
            val playing = exo?.playWhenReady != false
            now.hasPicture = false
            open(now, stream, at, playing)
        }
        refresh()
    }

    fun setCaptions(track: CaptionTrack?) {
        val now = playback ?: return
        now.track = track
        now.captions = null
        refresh()
        if (track == null) return
        Utils.threadPool.execute {
            val read = try {
                val page = WebPage.load(track.url)
                if (page.ok) Captions.read(page.text) else null
            } catch (e: Exception) {
                logger.error("Couldn't load captions", e)
                null
            }
            handler.post {
                if (now.track !== track) return@post
                now.captions = read
                if (read == null || read.isEmpty) {
                    now.track = null
                    Utils.showToast("Couldn't load these captions")
                }
                refresh()
            }
        }
    }

    fun playSong(index: Int) {
        val now = playback ?: return
        val song = now.songs.getOrNull(index) ?: return
        if (index != now.songIndex) {
            now.renewed = false
            now.resumeAt = null
        }
        now.songIndex = index
        now.stream = null
        now.loading = true
        now.problem = null
        now.ended = false
        exo?.stop()
        refresh()
        Utils.threadPool.execute {
            val result = attempt { song.load() }
            handler.post {
                if (playback !== now || now.songIndex != index) return@post
                val stream = result.first
                if (stream != null) begin(now, stream) else fail(now, result.second)
            }
        }
    }

    fun stop() {
        val now = playback ?: return
        playback = null
        handler.removeCallbacks(tick)
        handler.removeCallbacks(whileWaiting)
        pieces.clear()
        // A full screen without anything to show closes itself.
        val screen = full.get()
        full = WeakReference(null)
        inline = WeakReference(null)
        exo?.release()
        exo = null
        host.onStopped(this, now)
        screen?.refresh()
        host.onChanged()
        host.onProgress()
    }

    // endregion

    // region loading

    private fun load(now: Playback, fresh: Boolean) {
        now.loading = true
        now.problem = null
        refresh()
        Utils.threadPool.execute {
            val result = attempt {
                val known = if (fresh) null else answers.of(now.link)
                known ?: resolve(now.link).also { answers.keep(now.link, it) }
            }
            handler.post {
                if (playback !== now) return@post
                val found = result.first
                if (found == null) {
                    fail(now, result.second)
                } else if (found.stream != null) {
                    begin(now, found.stream)
                } else {
                    now.songs = found.songs
                    playSong(Math.min(now.songIndex, found.songs.size - 1))
                }
            }
        }
    }

    private fun resolve(link: ServiceLink): Resolved = when (link.service) {
        Service.YOUTUBE -> Resolved(YouTubeStreams.resolve(link.id, !VideoDownload.canJoin))
        Service.TWITCH -> Resolved(TwitchStreams.resolve(link))
        Service.TIKTOK -> Resolved(TikTokStreams.resolve(link))
        Service.SOUNDCLOUD -> SoundCloudStreams.resolve(link)
        Service.SPOTIFY -> SpotifyPreviews.resolve(link)
    }

    private fun <T> attempt(run: () -> T): Pair<T?, String> = try {
        Pair(run(), "")
    } catch (e: CantPlay) {
        Pair(null, e.message ?: "It can't be played here")
    } catch (e: IOException) {
        logger.error("Couldn't load an embed", e)
        Pair(null, "Couldn't connect")
    } catch (e: Exception) {
        // The site's answer isn't what it used to be.
        logger.error("Couldn't read an embed", e)
        Pair(null, "It can't be played here right now")
    }

    private fun fail(now: Playback, problem: String) {
        now.loading = false
        now.problem = problem
        exo?.stop()
        refresh()
    }

    private fun begin(now: Playback, stream: PlayableStream) {
        val old = now.version
        now.stream = stream
        val screen = context.resources.displayMetrics
        val screenSide = Math.min(screen.widthPixels, screen.heightPixels)
        val resumeAt = now.resumeAt
        now.resumeAt = null
        // Links asked for again keep the picked quality.
        now.version = if (resumeAt != null && old != null) stream.versionFor(old.side, screenSide) else stream.versionFor(host.defaultSide(), screenSide)
        now.loading = false
        val at = resumeAt ?: if (now.songs.isEmpty() && !stream.live) now.link.startMs else 0L
        // With new links it only plays on if it wasn't paused.
        open(now, stream, at, resumeAt == null || exo?.playWhenReady != false)
        handler.removeCallbacks(tick)
        handler.post(tick)
        refresh()
    }

    private fun open(now: Playback, stream: PlayableStream, at: Long, playing: Boolean) {
        val player = exo ?: make().also { exo = it }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(stream.headers["User-Agent"] ?: WebPage.BROWSER)
            .setDefaultRequestProperties(stream.headers.filterKeys { it != "User-Agent" })
            .setAllowCrossProtocolRedirects(true)
        val source: MediaSource = if (stream.hls != null) {
            limitSize(now.version)
            HlsMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(stream.hls))
        } else {
            pieces.clear()
            val video = now.version?.url?.let { file(http, it, stream.inPieces) }
            val audio = stream.audio?.takeIf { now.version?.silent != false }?.let { file(http, it, stream.inPieces) }
            when {
                video != null && audio != null -> MergingMediaSource(video, audio)
                else -> video ?: audio ?: return fail(now, "It can't be played here")
            }
        }
        // A livestream starts at its newest part, which only the player knows.
        if (stream.live) player.setMediaSource(source) else player.setMediaSource(source, at)
        player.playbackParameters = PlaybackParameters(now.speed)
        player.prepare()
        player.playWhenReady = playing
        val view = full.get() ?: inline.get()
        if (view != null) takeSurface(view)
        handler.removeCallbacks(whileWaiting)
        if (pieces.isNotEmpty()) handler.postDelayed(whileWaiting, WAIT_MS)
    }

    private fun file(from: DataSource.Factory, url: String, inPieces: Boolean): MediaSource {
        if (!inPieces) return ProgressiveMediaSource.Factory(from, FILES).createMediaSource(MediaItem.fromUri(url))
        val file = PieceSource.Factory(from)
        pieces.add(file)
        return ProgressiveMediaSource.Factory(file, FILES)
            .setLoadErrorHandlingPolicy(PieceSource.Patience(file))
            .createMediaSource(MediaItem.fromUri(url))
    }

    /** The files being played that are read in pieces. */
    private val pieces = ArrayList<PieceSource.Factory>()

    /** Runs while nothing is left to play: the rest is either on its way, or refused. */
    private val whileWaiting = object : Runnable {
        override fun run() {
            val now = playback ?: return
            if (now.loading || now.problem != null || exo?.playbackState != Player.STATE_BUFFERING) return
            if (pieces.any { it.refused }) refused(now) else handler.postDelayed(this, WAIT_MS)
        }
    }

    /** Links stop working after some hours or on another network, so new ones are asked for first. */
    private fun refused(now: Playback) {
        val at = position
        if (!now.renewed) {
            now.renewed = true
            now.resumeAt = at
            load(now, true)
            return
        }
        now.refusedAt = at
        fail(now, "${now.link.service.title} doesn't let other apps play the rest of this video")
    }

    /** For streams that choose their quality: none bigger than [version], and that one whatever the connection. */
    private fun limitSize(version: Version?) {
        val player = exo ?: return
        val limits = player.trackSelectionParameters.buildUpon()
        if (version == null) {
            limits.clearVideoSizeConstraints().setForceHighestSupportedBitrate(false)
        } else {
            // Its longer side for both, so that it also fits a portrait video.
            val side = Math.max(version.width, version.height)
            limits.setMaxVideoSize(side, side).setForceHighestSupportedBitrate(true)
        }
        player.trackSelectionParameters = limits.build()
    }

    private fun make(): ExoPlayer {
        val builder = ExoPlayer.Builder(context, DefaultRenderersFactory(context), MediaSource.Factory.UNSUPPORTED)
        // Alone, it may load up to 125 MB ahead.
        if (host.several()) builder.setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(SMALL_BUFFER).build())
        val player = builder.build()
        val kind = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        player.setAudioAttributes(kind, host.pausesOtherApps())
        player.setHandleAudioBecomingNoisy(true)
        player.addListener(Events())
        return player
    }

    private inner class Events : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            val now = playback ?: return
            handler.removeCallbacks(whileWaiting)
            if (state == Player.STATE_BUFFERING && pieces.isNotEmpty()) handler.postDelayed(whileWaiting, WAIT_MS)
            if (state == Player.STATE_ENDED && !now.ended) {
                if (now.songIndex + 1 < now.songs.size) {
                    playSong(now.songIndex + 1)
                    return
                }
                now.ended = true
                host.onEnded(this@StreamPlayer, now)
            }
            refresh()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                handler.removeCallbacks(tick)
                handler.post(tick)
            }
            refresh()
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            val now = playback ?: return
            if (size.width <= 0 || size.height <= 0) return
            now.width = Math.round(size.width * size.pixelWidthHeightRatio)
            now.height = size.height
            refresh()
        }

        override fun onRenderedFirstFrame() {
            playback?.hasPicture = true
            refresh()
        }

        override fun onPlayerError(error: PlaybackException) {
            val now = playback ?: return
            logger.error("Couldn't play an embed from ${now.link.service.title}", error)
            // Links only work for a while: ask for new ones, once.
            if (!now.renewed) {
                now.renewed = true
                now.resumeAt = position.takeIf { it > 0 }
                if (now.songs.isEmpty()) load(now, true) else playSong(now.songIndex)
            } else {
                fail(now, "Couldn't play it")
            }
        }
    }

    // endregion

    /** Runs while something plays, and while a paused song may need the floating player. */
    private val tick = object : Runnable {
        override fun run() {
            val now = playback ?: return
            inline.get()?.progress()
            full.get()?.progress()
            host.onProgress()
            if (isPlaying || now.link.service.audio) handler.postDelayed(this, if (isPlaying) 200 else 500)
        }
    }

    private companion object {
        const val WAIT_MS = 700L

        /** How much each player loads ahead when there can be several: about 24 seconds of a sharp 1080p video. */
        const val SMALL_BUFFER = 24 * 1024 * 1024

        /** The file types the sites have. Media3's own list has every type it knows. */
        val FILES = ExtractorsFactory {
            arrayOf(
                FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED),
                Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED),
                Mp3Extractor(),
            )
        }
    }
}
