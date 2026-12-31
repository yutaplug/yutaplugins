package com.github.yutaplug.fixes.newserversettings.sounds

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.aliucord.Utils
import com.github.yutaplug.fixes.voicemessages.AudioFileConverter
import com.github.yutaplug.fixes.voicemessages.ClipEncoder
import com.github.yutaplug.fixes.voicemessages.VoiceFormat
import java.io.ByteArrayOutputStream
import java.io.File

/** An audio file picked to be a sound. */
internal class PickedSound private constructor(
    private val uri: Uri,
    val name: String,
    val millis: Int,
    /** The file itself when Discord takes it as it is, or null. */
    private val ready: ByteArray?,
    private val kind: SoundRules.Kind,
) {
    /** The longest part of it that can be used. */
    val longest: Int
        get() = if (ready != null) millis else Math.min(millis, SoundRules.LONGEST_CUT_MS)

    /** The part from [start] on, [length] long, to listen to. Blocking. */
    fun part(context: Context, start: Int, length: Int): ShortArray = SoundAudio.decode(context, uri, start, length)

    /** The same part as Discord wants it in an upload. Blocking; throws with a reason to show. */
    fun upload(context: Context, start: Int, length: Int): String {
        if (ready != null && start == 0 && length == millis) return link(ready, kind.mime!!)
        return link(SoundAudio.encode(context, part(context, start, length)), "audio/ogg")
    }

    private fun link(bytes: ByteArray, mime: String) = "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)

    companion object {
        /** Blocking; throws with a reason to show. */
        fun read(context: Context, uri: Uri): PickedSound {
            val start = startOf(context, uri)
            val kind = SoundRules.kindOf(start)
            val millis = AudioFileConverter.millisOf(context, uri)
                ?: SoundAudio.millis(SoundAudio.decode(context, uri, 0, UNKNOWN_LENGTH_MS))
            if (millis <= 0) throw IllegalStateException("That file has no sound")
            val fits = kind.mime != null && start.size <= SoundRules.MOST_BYTES && millis <= SoundRules.LONGEST_MS
            // Android only encodes what Discord takes from Android 10 on.
            if (!fits && !VoiceFormat.opus) {
                throw IllegalStateException("This phone can only add MP3 or OGG files up to 5.2 seconds and 512 KB")
            }
            return PickedSound(uri, SoundRules.nameOf(fileName(context, uri)), millis, if (fits) start else null, kind)
        }

        /** The whole file when Discord would take one that big, otherwise a little more than that of it. */
        private fun startOf(context: Context, uri: Uri): ByteArray {
            val input = context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Couldn't read the file")
            input.use {
                val all = ByteArrayOutputStream()
                val part = ByteArray(32 * 1024)
                while (all.size() <= SoundRules.MOST_BYTES) {
                    val read = it.read(part)
                    if (read < 0) break
                    all.write(part, 0, read)
                }
                return all.toByteArray()
            }
        }

        private fun fileName(context: Context, uri: Uri): String {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
                if (row.moveToFirst() && !row.isNull(0)) return row.getString(0)
            }
            return ""
        }

        /** How much is read of a file that doesn't say how long it is. */
        private const val UNKNOWN_LENGTH_MS = 10_000
    }
}

/** Sounds as one channel of 16-bit samples at 48 kHz. */
internal object SoundAudio {
    private const val PER_MS = VoiceFormat.SAMPLE_RATE / 1000

    /** Enough that a short sound with music in it isn't changed audibly, and far below Discord's size limit. */
    private const val BIT_RATE = 128_000

    fun millis(samples: ShortArray) = samples.size / PER_MS

    /** Blocking; throws with a reason to show. */
    fun decode(context: Context, uri: Uri, start: Int, length: Int): ShortArray {
        val samples = ShortArray(length * PER_MS)
        var filled = 0
        AudioFileConverter.decode(context, uri, start / 1000.0) { part, count ->
            val take = Math.min(count, samples.size - filled)
            System.arraycopy(part, 0, samples, filled, take)
            filled += take
            filled < samples.size
        }
        return if (filled == samples.size) samples else samples.copyOf(filled)
    }

    /** Makes an OGG file of [samples]. Blocking. */
    fun encode(context: Context, samples: ShortArray): ByteArray {
        if (samples.isEmpty()) throw IllegalStateException("There's no sound in that part")
        val file = File.createTempFile("sound", ".ogg", context.cacheDir)
        try {
            val encoder = ClipEncoder(file, BIT_RATE)
            try {
                encoder.write(samples, samples.size)
                encoder.finish()
            } catch (e: Throwable) {
                encoder.abort()
                throw e
            }
            return file.readBytes()
        } finally {
            file.delete()
        }
    }
}

/** Plays one sound at a time, just for you. Main thread only. */
internal class SoundPreview {
    private var track: AudioTrack? = null
    private var onEnd: (() -> Unit)? = null
    private val end = Runnable { stop() }

    /** [volume] is from 0 to 100. [onEnd] runs once, also when it's stopped. */
    fun play(samples: ShortArray, volume: Int, onEnd: () -> Unit) {
        stop()
        if (samples.isEmpty()) return onEnd()
        val made = AudioTrack(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(VoiceFormat.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build(),
            samples.size * 2,
            AudioTrack.MODE_STATIC,
            AudioManager.AUDIO_SESSION_ID_GENERATE,
        )
        track = made
        this.onEnd = onEnd
        made.write(samples, 0, samples.size)
        made.setVolume(volume / 100f)
        made.play()
        // The last of it is still on its way to the speaker when the time is up.
        Utils.mainThread.postDelayed(end, SoundAudio.millis(samples) + 200L)
    }

    fun setVolume(volume: Int) {
        track?.setVolume(volume / 100f)
    }

    fun stop() {
        Utils.mainThread.removeCallbacks(end)
        track?.release()
        track = null
        val then = onEnd
        onEnd = null
        then?.invoke()
    }
}
