package com.github.yutaplug.fixes.voicemessages

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import java.io.File
import java.nio.ByteOrder

/** A finished voice message, ready to upload. */
internal class VoiceClip(val file: File, val mime: String, val fileName: String, val seconds: Double, val waveform: ByteArray)

/** Thrown with a message meant for the user. */
internal class VoiceError(message: String) : Exception(message)

/**
 * One channel at 48 kHz, Opus in an Ogg file, as official clients send (they use 32 kbps; the bitrate here is the
 * fix's Quality option, [kbps]). Android only encodes Opus and writes Ogg from Android 10; older phones send AAC in an
 * MP4 (.m4a) file, which Discord plays as a voice message too.
 */
internal object VoiceFormat {
    const val SAMPLE_RATE = 48_000

    /** The Opus bitrate picked in the fix's options, in kbps. */
    @Volatile var kbps = DEFAULT_KBPS

    /** The encoder's bitrate: [kbps] for Opus; AAC needs more for the same quality, so it gets 32 kbps more. */
    val bitRate get() = (if (opus) kbps else kbps + 32) * 1000

    /**
     * Longest message made here: 20 minutes, or less at a high bitrate so the file stays under Discord's 10 MB upload
     * limit without Nitro (with some room for the file's own overhead).
     */
    val maxSeconds get() = Math.min(20 * 60, (UPLOAD_LIMIT_BITS / bitRate).toInt())

    const val DEFAULT_KBPS = 64
    private const val UPLOAD_LIMIT_BITS = 9_500_000L * 8

    val opus: Boolean by lazy {
        Build.VERSION.SDK_INT >= 29 && try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_AUDIO_OPUS, true) }
            }
        } catch (_: Throwable) {
            false
        }
    }

    val mime get() = if (opus) "audio/ogg" else "audio/mp4"
    val fileName get() = if (opus) "voice-message.ogg" else "voice-message.m4a"
}

/** Encodes mono 16-bit PCM at 48 kHz into [file], in [VoiceFormat]. */
internal class ClipEncoder(private val file: File, bitRate: Int = VoiceFormat.bitRate) {
    private val codec: MediaCodec

    /** Opus goes into Fixes' own Ogg writer, AAC into Android's MP4 muxer. */
    private val ogg: OggOpusWriter?
    private val muxer: MediaMuxer?
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxing = false
    private var written = 0L

    init {
        val opus = VoiceFormat.opus
        val type = if (opus) MediaFormat.MIMETYPE_AUDIO_OPUS else MediaFormat.MIMETYPE_AUDIO_AAC
        val format = MediaFormat.createAudioFormat(type, VoiceFormat.SAMPLE_RATE, 1)
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        if (!opus) format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        codec = MediaCodec.createEncoderByType(type)
        try {
            // Android's Opus encoder doesn't run at its best by default; its highest complexity costs little for one
            // voice channel and sounds clearer at the same bitrate.
            if (opus) {
                try {
                    val range = codec.codecInfo.getCapabilitiesForType(type).encoderCapabilities?.complexityRange
                    if (range != null) format.setInteger(MediaFormat.KEY_COMPLEXITY, range.upper)
                } catch (_: Throwable) {
                }
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            ogg = if (opus) OggOpusWriter(file) else null
            muxer = if (opus) null else MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (e: Throwable) {
            codec.release()
            throw e
        }
    }

    /** Seconds of audio written so far. */
    val seconds get() = written.toDouble() / VoiceFormat.SAMPLE_RATE

    fun write(samples: ShortArray, count: Int) {
        var done = 0
        while (done < count) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index < 0) {
                drain(false)
                continue
            }
            val buffer = codec.getInputBuffer(index) ?: continue
            buffer.clear()
            val take = Math.min(count - done, buffer.remaining() / 2)
            buffer.order(ByteOrder.nativeOrder()).asShortBuffer().put(samples, done, take)
            codec.queueInputBuffer(index, 0, take * 2, written * 1_000_000L / VoiceFormat.SAMPLE_RATE, 0)
            written += take
            done += take
            drain(false)
        }
    }

    /** Ends the stream and closes the file. */
    fun finish() {
        try {
            var queued = false
            var tries = 0
            while (!queued && tries++ < 100) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    codec.queueInputBuffer(index, 0, 0, written * 1_000_000L / VoiceFormat.SAMPLE_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    queued = true
                } else {
                    drain(false)
                }
            }
            drain(true)
            if (!muxing) throw VoiceError("Nothing was recorded")
            if (ogg != null) ogg.finish(written) else muxer?.stop()
        } finally {
            release()
        }
    }

    /** Stops without a usable file. */
    fun abort() {
        release()
        file.delete()
    }

    private var released = false

    private fun release() {
        if (released) return
        released = true
        try {
            codec.stop()
        } catch (_: Throwable) {
        }
        codec.release()
        ogg?.close()
        try {
            muxer?.release()
        } catch (_: Throwable) {
        }
    }

    private fun drain(toEnd: Boolean) {
        var idle = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (toEnd) 10_000L else 0L)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                // At the end, the encoder still has buffered audio; give it up to ~3 seconds.
                if (!toEnd || ++idle > 300) return
            } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!muxing) {
                    if (ogg != null) {
                        ogg.start(codec.outputFormat)
                    } else if (muxer != null) {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    muxing = true
                }
            } else if (index >= 0) {
                val buffer = codec.getOutputBuffer(index)
                // The codec setup (Opus header, AAC config) reaches the file through the output format instead.
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && muxing && buffer != null) {
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    if (ogg != null) ogg.write(buffer, info.size) else muxer?.writeSampleData(track, buffer, info)
                }
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
    }
}

/**
 * The waveform Discord shows: one byte per point, at most 256 points. Loudness (RMS) is measured every 100 ms, like
 * official clients, then grouped down to 256 points and scaled to the loudest one so quiet recordings still show.
 */
internal class WaveformMeter {
    private val levels = ArrayList<Float>()
    private var sum = 0.0
    private var count = 0

    /** The last 100 ms's loudness, 0 to 1, for the live meter. */
    @Volatile var latest = 0f
        private set

    fun add(samples: ShortArray, size: Int) {
        var i = 0
        while (i < size) {
            val value = samples[i++].toDouble()
            sum += value * value
            if (++count == WINDOW) close()
        }
    }

    private fun close() {
        val level = (Math.sqrt(sum / count) / 32768.0).toFloat()
        synchronized(levels) { levels.add(level) }
        latest = level
        sum = 0.0
        count = 0
    }

    fun bytes(): ByteArray {
        if (count > 0) close()
        val all = synchronized(levels) { ArrayList(levels) }
        if (all.isEmpty()) return ByteArray(1)
        val points = Math.min(MAX_POINTS, all.size)
        val grouped = FloatArray(points)
        var point = 0
        while (point < points) {
            val from = point * all.size / points
            val to = Math.max(from + 1, (point + 1) * all.size / points)
            var loudest = 0f
            var j = from
            while (j < to) loudest = Math.max(loudest, all[j++])
            grouped[point++] = loudest
        }
        var peak = 0f
        for (level in grouped) peak = Math.max(peak, level)
        val result = ByteArray(points)
        var k = 0
        while (k < points) {
            val scaled = if (peak <= 0f) 0 else Math.round(grouped[k] / peak * 255f)
            result[k] = Math.min(255, Math.max(0, scaled)).toByte()
            k++
        }
        return result
    }

    private companion object {
        const val WINDOW = VoiceFormat.SAMPLE_RATE / 10
        const val MAX_POINTS = 256
    }
}

/**
 * Turns interleaved 16-bit PCM of any rate and channel count into mono at 48 kHz (channels averaged, rate changed by
 * linear interpolation, which is plenty for speech), and hands it to [output].
 */
internal class MonoResampler(private val rate: Int, private val channels: Int, private val output: (ShortArray, Int) -> Unit) {
    private val step = rate.toDouble() / VoiceFormat.SAMPLE_RATE
    private var position = 0.0
    private var previous = 0f
    private var mono = FloatArray(0)
    private var out = ShortArray(0)

    fun write(interleaved: ShortArray, size: Int) {
        val frames = size / channels
        if (frames == 0) return
        if (mono.size < frames) mono = FloatArray(frames)
        var f = 0
        while (f < frames) {
            var total = 0
            var c = 0
            while (c < channels) total += interleaved[f * channels + c++]
            mono[f++] = total.toFloat() / channels
        }
        val needed = (frames / step).toInt() + 2
        if (out.size < needed) out = ShortArray(needed)
        var made = 0
        // Positions are in this chunk's frames; -1 is the last frame of the chunk before.
        var p = position
        while (p < frames - 1) {
            val i = Math.floor(p).toInt()
            val fraction = (p - i).toFloat()
            val a = if (i < 0) previous else mono[i]
            val b = mono[i + 1]
            out[made++] = Math.max(-32768f, Math.min(32767f, a + (b - a) * fraction)).toInt().toShort()
            p += step
        }
        position = p - frames
        previous = mono[frames - 1]
        if (made > 0) output(out, made)
    }
}

/** Records from the microphone into a voice message, on its own thread. */
internal class VoiceRecorder(private val file: File) {
    private val meter = WaveformMeter()
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var failure: Throwable? = null
    private var encoder: ClipEncoder? = null

    val level get() = meter.latest
    val seconds get() = encoder?.seconds ?: 0.0

    /** Whether it stopped by itself: the length limit, or an error. */
    val stoppedEarly get() = !running && thread != null

    @SuppressLint("MissingPermission")
    fun start() {
        var record: AudioRecord? = null
        var rate = 0
        for (candidate in intArrayOf(48_000, 44_100, 16_000)) {
            val minimum = AudioRecord.getMinBufferSize(candidate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minimum <= 0) continue
            val attempt = try {
                AudioRecord(MediaRecorder.AudioSource.MIC, candidate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minimum * 4)
            } catch (_: Throwable) {
                null
            }
            if (attempt?.state == AudioRecord.STATE_INITIALIZED) {
                record = attempt
                rate = candidate
                break
            }
            attempt?.release()
        }
        if (record == null) throw VoiceError("Couldn't open the microphone")
        val clip = ClipEncoder(file)
        encoder = clip
        val resampler = MonoResampler(rate, 1) { samples, count ->
            meter.add(samples, count)
            clip.write(samples, count)
        }
        try {
            record.startRecording()
        } catch (e: Throwable) {
            record.release()
            clip.abort()
            throw VoiceError("Couldn't start recording: the microphone may be in use")
        }
        running = true
        thread = Thread({
            val buffer = ShortArray(2048)
            try {
                while (running) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read < 0) throw VoiceError("The microphone stopped working")
                    if (read > 0) resampler.write(buffer, read)
                    if (clip.seconds >= VoiceFormat.maxSeconds) running = false
                }
            } catch (e: Throwable) {
                failure = e
                running = false
            } finally {
                try {
                    record.stop()
                } catch (_: Throwable) {
                }
                record.release()
            }
        }, "Fixes voice recorder").apply { start() }
    }

    /** Stops and returns the message. Blocking (finishes the file). */
    fun finish(): VoiceClip {
        running = false
        thread?.join()
        val clip = encoder ?: throw VoiceError("Nothing was recorded")
        failure?.let {
            clip.abort()
            throw it as? VoiceError ?: VoiceError("Recording failed: ${it.message}")
        }
        if (clip.seconds < 0.5) {
            clip.abort()
            throw VoiceError("That was too short to send")
        }
        clip.finish()
        return VoiceClip(file, VoiceFormat.mime, VoiceFormat.fileName, clip.seconds, meter.bytes())
    }

    /** Stops and throws the recording away. */
    fun cancel() {
        running = false
        thread?.join()
        encoder?.abort()
        file.delete()
    }
}

/** Decodes any audio file Android can play, and encodes it as a voice message. Blocking. */
internal object AudioFileConverter {
    fun convert(context: Context, uri: Uri, file: File): VoiceClip {
        var encoder: ClipEncoder? = null
        try {
            if ((millisOf(context, uri) ?: 0) / 1000.0 > VoiceFormat.maxSeconds) throw tooLong()
            val clip = ClipEncoder(file)
            encoder = clip
            val meter = WaveformMeter()
            decode(context, uri) { samples, count ->
                meter.add(samples, count)
                clip.write(samples, count)
                if (clip.seconds > VoiceFormat.maxSeconds) throw tooLong()
                true
            }
            if (clip.seconds < 0.5) throw VoiceError("That file is too short to send")
            val seconds = clip.seconds
            encoder = null
            clip.finish()
            return VoiceClip(file, VoiceFormat.mime, VoiceFormat.fileName, seconds, meter.bytes())
        } catch (e: Throwable) {
            encoder?.abort()
            file.delete()
            throw e as? VoiceError ?: VoiceError("Couldn't convert that file: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun tooLong() = VoiceError("Voice messages can be up to ${VoiceFormat.maxSeconds / 60} minutes long")

    /** How long a file is, or null when it doesn't say. */
    fun millisOf(context: Context, uri: Uri): Int? {
        val extractor = MediaExtractor()
        try {
            val (_, format) = open(extractor, context, uri)
            if (!format.containsKey(MediaFormat.KEY_DURATION)) return null
            return (format.getLong(MediaFormat.KEY_DURATION) / 1000).toInt()
        } finally {
            extractor.release()
        }
    }

    /** Gives [extractor] the file, and returns the number and format of its sound. */
    private fun open(extractor: MediaExtractor, context: Context, uri: Uri): Pair<Int, MediaFormat> {
        try {
            extractor.setDataSource(context, uri, null)
        } catch (_: Throwable) {
            throw VoiceError("Couldn't read that file")
        }
        var t = 0
        while (t < extractor.trackCount) {
            val format = extractor.getTrackFormat(t)
            if (format.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) return t to format
            t++
        }
        throw VoiceError("That file has no audio")
    }

    /**
     * Gives [output] the file's sound as one channel at 48 kHz, from [start] seconds on, until its end or until
     * [output] returns false.
     */
    fun decode(context: Context, uri: Uri, start: Double = 0.0, output: (ShortArray, Int) -> Boolean) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            val (trackIndex, format) = open(extractor, context, uri)
            extractor.selectTrack(trackIndex)
            if (start > 0) extractor.seekTo((start * 1_000_000).toLong(), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val type = format.getString(MediaFormat.KEY_MIME)!!
            val codec = try {
                MediaCodec.createDecoderByType(type).also { it.configure(format, null, null, 0) }
            } catch (_: Throwable) {
                throw VoiceError("This phone can't play that kind of audio")
            }
            decoder = codec
            codec.start()

            var resampler: MonoResampler? = null
            var floats = false
            var rate = 0
            var channels = 1
            var wanted = true
            fun outputFormat(changed: MediaFormat) {
                rate = changed.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = Math.max(1, changed.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                floats = Build.VERSION.SDK_INT >= 24 && changed.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    changed.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                resampler = MonoResampler(rate, channels) { samples, count ->
                    if (wanted) wanted = output(samples, count)
                }
            }

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var pcm = ShortArray(0)
            while (!outputDone) {
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = codec.getInputBuffer(index)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val index = codec.dequeueOutputBuffer(info, 10_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outputFormat(codec.outputFormat)
                } else if (index >= 0) {
                    if (resampler == null) outputFormat(codec.outputFormat)
                    val buffer = codec.getOutputBuffer(index)
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val ordered = buffer.order(ByteOrder.nativeOrder())
                        val count: Int
                        if (floats) {
                            val source = ordered.asFloatBuffer()
                            count = source.remaining()
                            if (pcm.size < count) pcm = ShortArray(count)
                            var i = 0
                            while (i < count) pcm[i++] = (Math.max(-1f, Math.min(1f, source.get())) * 32767f).toInt().toShort()
                        } else {
                            val source = ordered.asShortBuffer()
                            count = source.remaining()
                            if (pcm.size < count) pcm = ShortArray(count)
                            source.get(pcm, 0, count)
                        }
                        // Seeking goes to a place before the start, so what's before it is still left out here.
                        val early = Math.round((start - info.presentationTimeUs / 1_000_000.0) * rate)
                        val skipped = if (start > 0 && early > 0) Math.min(count.toLong(), early * channels).toInt() else 0
                        if (skipped > 0) System.arraycopy(pcm, skipped, pcm, 0, count - skipped)
                        resampler?.write(pcm, count - skipped)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (!wanted || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        } finally {
            try {
                decoder?.stop()
            } catch (_: Throwable) {
            }
            decoder?.release()
            extractor.release()
        }
    }
}
