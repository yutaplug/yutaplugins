package com.github.yutaplug.fixes.voice

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import com.aliucord.Logger
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Plays the mic back to you through the voice changer, to try an effect before (or without) a call. It reads the mic in
 * 10 ms pieces, as Discord's call does, runs them through its own [VoiceChanger.Shaper] with the settings in use
 * right now, and plays them at once. The call's own audio isn't touched.
 */
internal class HearYourself(private val logger: Logger) {
    @Volatile private var running = false
    private var thread: Thread? = null

    val isRunning get() = running

    /** False when the mic or the speaker couldn't be opened (no mic permission, or the mic is in use). */
    fun start(): Boolean {
        if (running) return true
        val inSize = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val outSize = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (inSize <= 0 || outSize <= 0) return false
        val mic = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(inSize, PIECE * 4))
        } catch (e: Throwable) {
            logger.warn("Hear yourself: no mic: $e")
            return false
        }
        if (mic.state != AudioRecord.STATE_INITIALIZED) {
            mic.release()
            return false
        }
        @Suppress("DEPRECATION")
        val speaker = AudioTrack(
            AudioManager.STREAM_MUSIC,
            RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            Math.max(outSize, PIECE * 4),
            AudioTrack.MODE_STREAM,
        )
        if (speaker.state != AudioTrack.STATE_INITIALIZED) {
            mic.release()
            speaker.release()
            return false
        }
        running = true
        val loop = Thread({ play(mic, speaker) }, "FixesHearYourself")
        thread = loop
        loop.start()
        return true
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    private fun play(mic: AudioRecord, speaker: AudioTrack) {
        val shaper = VoiceChanger.Shaper()
        val piece = ByteBuffer.allocateDirect(PIECE).order(ByteOrder.nativeOrder())
        val out = ByteArray(PIECE)
        try {
            Microphone.choose(mic)
            mic.startRecording()
            speaker.play()
            while (running) {
                piece.clear()
                val got = mic.read(piece, PIECE)
                if (got <= 0) continue
                val tuning = VoiceChanger.tuning
                if (tuning.effect != VoiceChanger.Effect.OFF) shaper.process(piece, got, RATE, 1, tuning)
                piece.position(0)
                piece.get(out, 0, got)
                speaker.write(out, 0, got)
            }
        } catch (e: Throwable) {
            logger.warn("Hear yourself stopped: $e")
        } finally {
            running = false
            try {
                mic.stop()
            } catch (_: Throwable) {
            }
            try {
                speaker.stop()
            } catch (_: Throwable) {
            }
            mic.release()
            speaker.release()
        }
    }

    private companion object {
        const val RATE = 48_000

        /** 10 ms of 16-bit mono audio. */
        const val PIECE = RATE / 100 * 2
    }
}
