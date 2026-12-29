package com.github.yutaplug.fixes.audioplayer

import com.aliucord.Logger
import com.discord.player.AppMediaPlayer
import b.i.a.c.f3.b0.b as PlayerMessage
import b.i.a.c.k2 as SimpleExoPlayer
import b.i.a.c.x1 as PlaybackParameters

/** How fast voice messages play: one speed for all of them until the app restarts, like in Discord's web client. */
internal class VoiceSpeed(private val logger: Logger) {
    private var step = NORMAL

    /** What the player was last set to. It keeps its speed from one file to the next. */
    var applied = 1f
        private set

    val label get() = LABELS[step]

    fun next() {
        step = (step + 1) % SPEEDS.size
    }

    /** A new player starts at the normal speed. */
    fun forgetPlayer() {
        applied = 1f
    }

    /**
     * Sets the speed of [player] for a voice message, or the normal one for another file. Discord's copy of ExoPlayer
     * has no `setPlaybackParameters` anymore, but its playback thread still knows the message that method sent. The
     * player counts the messages it waits for, and ignores what it's told until all of them were answered.
     */
    fun apply(player: AppMediaPlayer, voice: Boolean) {
        val wanted = if (voice) SPEEDS[step] else 1f
        if (wanted == applied) return
        try {
            val exo = (player.f as SimpleExoPlayer).e
            val message = exo.i.q.i(SET_PLAYBACK_PARAMETERS, PlaybackParameters(wanted, 1f)) as PlayerMessage
            exo.x++
            message.b()
            applied = wanted
        } catch (e: Throwable) {
            logger.error("Couldn't change the speed", e)
        }
    }

    private companion object {
        /** The web client's speeds, from the normal one on. */
        val SPEEDS = floatArrayOf(1f, 1.5f, 2f, 0.75f)
        val LABELS = arrayOf("1X", "1.5X", "2X", "0.75X")
        const val NORMAL = 0

        /** ExoPlayerImplInternal's MSG_SET_PLAYBACK_PARAMETERS. */
        const val SET_PLAYBACK_PARAMETERS = 4
    }
}
