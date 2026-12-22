package com.github.yutaplug.fixes.christmas

import android.content.Context
import android.content.res.Resources
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.aliucord.Logger
import com.aliucord.Utils

/**
 * Plays `raw/ho_ho_ho.wav` (16-bit mono, with the usual 44-byte header) at the media volume. Silent while the phone is
 * on silent or vibrate, or in a call.
 */
internal class HoHoHo {
    private var track: AudioTrack? = null
    private val release = Runnable { stop() }

    fun play(context: Context, resources: Resources?, logger: Logger) {
        stop()
        try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || audio.mode != AudioManager.MODE_NORMAL) {
                logger.info("No sound: the phone is on silent or in a call")
                return
            }
            val id = resources?.getIdentifier("ho_ho_ho", "raw", "com.github.yutaplug.fixes") ?: 0
            if (id == 0) throw IllegalStateException("The sound is missing")
            val file = resources!!.openRawResource(id).use { it.readBytes() }
            val length = file.size - HEADER
            val player = AudioTrack(
                AudioManager.STREAM_MUSIC,
                RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                length,
                AudioTrack.MODE_STATIC,
            )
            track = player
            player.write(file, HEADER, length)
            player.play()
            Utils.mainThread.postDelayed(release, length * 1000L / (RATE * 2) + 1000L)
        } catch (e: Throwable) {
            logger.error("Could not play the sound", e)
            stop()
        }
    }

    fun stop() {
        Utils.mainThread.removeCallbacks(release)
        val player = track ?: return
        track = null
        try {
            player.release()
        } catch (_: Throwable) {
        }
    }

    private companion object {
        const val HEADER = 44
        const val RATE = 32000
    }
}
