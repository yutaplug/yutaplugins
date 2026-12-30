package com.github.yutaplug.fixes.embedplayer

import android.content.Context
import android.media.AudioManager

/**
 * Makes other apps pause while several embeds play. A single player asks Android for that itself, but two of them
 * would take it from each other, and each would pause the other. So here they have it together.
 */
internal class SharedFocus(
    context: Context,
    /** Whether the players have it together at all, and other apps should pause. */
    private val wanted: () -> Boolean,
    private val players: () -> List<StreamPlayer>,
) : AudioManager.OnAudioFocusChangeListener {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var held = false

    /** Paused for something short, like a phone call, and played on after it. */
    private val waiting = ArrayList<StreamPlayer>()

    /** Called whenever a player starts, pauses or stops. */
    @Suppress("DEPRECATION")
    fun update() {
        val playing = players().any { it.wantsToPlay }
        if (playing && !held && wanted()) {
            waiting.clear()
            held = audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (held) {
                for (player in players()) player.setQuiet(false)
            } else {
                // Refused, like during a phone call.
                pauseAll()
            }
        } else if (!playing && held) {
            stop()
        }
    }

    @Suppress("DEPRECATION")
    fun stop() {
        held = false
        waiting.clear()
        audio.abandonAudioFocus(this)
    }

    override fun onAudioFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                held = true
                val paused = ArrayList(waiting)
                waiting.clear()
                for (player in players()) player.setQuiet(false)
                for (player in paused) player.resume()
                update()
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                held = false
                waiting.clear()
                pauseAll()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                held = false
                for (player in players()) if (player.wantsToPlay) waiting.add(player)
                pauseAll()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> for (player in players()) player.setQuiet(true)
        }
    }

    private fun pauseAll() {
        for (player in ArrayList(players())) player.pause()
    }
}
