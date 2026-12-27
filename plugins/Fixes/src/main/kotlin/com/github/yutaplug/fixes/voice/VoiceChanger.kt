package com.github.yutaplug.fixes.voice

import android.media.AudioRecord
import com.aliucord.Logger
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.github.yutaplug.fixes.FixPatcher
import org.webrtc.voiceengine.WebRtcAudioManager
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Changes your voice before Discord's voice engine compresses it. Discord 126.21 records the mic with WebRTC's
 * `WebRtcAudioRecord`, whose thread ("AudioRecordJavaThread") reads 10 ms of 16-bit PCM at a time with
 * `AudioRecord.read(ByteBuffer, Int)` and then hands the buffer to the native engine, so an after-hook on that read
 * can change the samples in place. The relay, DAVE and everything after it see ordinary (changed) audio.
 *
 * On phones where the engine records through OpenSL ES instead, the mic never reaches Java, so while an effect is on
 * the OpenSL ES blocklist override is forced on; that only applies when the engine starts (a restart if it already has).
 *
 * Each effect has its own settings ([Tuning]), changed on [VoiceChangerSheet]; they apply right away, also mid-call.
 */
internal object VoiceChanger {
    /** The effects, by the names they're saved under. */
    object Effect {
        const val OFF = "OFF"
        const val PITCH = "PITCH"
        const val ROBOT = "ROBOT"
        const val RADIO = "RADIO"
        const val ECHO = "ECHO"

        val ALL = listOf(OFF, PITCH, ROBOT, RADIO, ECHO)

        fun title(effect: String) = when (effect) {
            PITCH -> "Pitch"
            ROBOT -> "Robot"
            RADIO -> "Radio"
            ECHO -> "Echo"
            else -> "Off"
        }
    }

    /** Everything that shapes the effect, read by the recording thread as one snapshot. */
    class Tuning(
        val effect: String,
        /** Semitones up (positive) or down, -12 to 12. */
        val pitch: Int,
        /** The robot's buzz, in Hz. */
        val robotHz: Int,
        /** How hard the radio distorts, 0 to 100. */
        val radioDrive: Int,
        val echoMs: Int,
        /** How much of each echo comes back again, 0 to 80. */
        val echoRepeat: Int,
        /** How much of the changed voice is heard over your own, 0 to 100. */
        val strength: Int,
        /** Mic volume while an effect is on, 0 to 200. */
        val volume: Int,
    ) {
        fun title() = when (effect) {
            Effect.PITCH -> if (pitch < 0) "Deeper voice" else "Higher voice"
            else -> Effect.title(effect)
        }
    }

    // Saved settings. The effect's key is the one the first version saved its choice under.
    const val EFFECT_KEY = "voiceChangerEffect"
    const val PITCH_KEY = "voiceChanger.pitch"
    const val ROBOT_KEY = "voiceChanger.robotHz"
    const val RADIO_KEY = "voiceChanger.radioDrive"
    const val ECHO_MS_KEY = "voiceChanger.echoMs"
    const val ECHO_REPEAT_KEY = "voiceChanger.echoRepeat"
    const val STRENGTH_KEY = "voiceChanger.strength"
    const val VOLUME_KEY = "voiceChanger.volume"

    private const val THREAD_NAME = "AudioRecordJavaThread"

    @Volatile var tuning = Tuning(Effect.OFF, 0, 50, 60, 250, 40, 100, 100)
        private set

    fun load(settings: SettingsAPI) {
        var effect = settings.getString(EFFECT_KEY, Effect.OFF)
        // The first version's two pitch effects, now presets of one.
        val oldPitch = when (effect) {
            "HIGH" -> 7
            "DEEP" -> -6
            else -> null
        }
        if (oldPitch != null) {
            effect = Effect.PITCH
            settings.setString(EFFECT_KEY, effect)
            if (!settings.exists(PITCH_KEY)) settings.setInt(PITCH_KEY, oldPitch)
        }
        if (effect !in Effect.ALL) effect = Effect.OFF
        tuning = Tuning(
            effect,
            bounded(settings.getInt(PITCH_KEY, 5), -12, 12),
            bounded(settings.getInt(ROBOT_KEY, 50), 20, 200),
            bounded(settings.getInt(RADIO_KEY, 60), 0, 100),
            bounded(settings.getInt(ECHO_MS_KEY, 250), 50, 800),
            bounded(settings.getInt(ECHO_REPEAT_KEY, 40), 0, 80),
            bounded(settings.getInt(STRENGTH_KEY, 100), 0, 100),
            bounded(settings.getInt(VOLUME_KEY, 100), 0, 200),
        )
        if (effect != Effect.OFF) keepMicOnJava()
    }

    private fun bounded(value: Int, low: Int, high: Int) = Math.max(low, Math.min(high, value))

    /** For the next time the engine starts. [Microphone] needs it too. */
    fun keepMicOnJava() {
        try {
            WebRtcAudioManager.setBlacklistDeviceForOpenSLESUsage(true)
        } catch (_: Throwable) {
        }
    }

    fun patch(patcher: FixPatcher, logger: Logger) {
        // Discord sets the OpenSL ES override when its engine starts; keep the mic on the Java path while an effect is on
        // or a microphone is chosen.
        patcher.patch(
            WebRtcAudioManager::class.java.getDeclaredMethod("setBlacklistDeviceForOpenSLESUsage", java.lang.Boolean.TYPE),
            PreHook { param -> if (tuning.effect != Effect.OFF || Microphone.needsJava) param.args[0] = true },
        )
        if (tuning.effect != Effect.OFF || Microphone.needsJava) keepMicOnJava()

        patcher.patch(
            AudioRecord::class.java.getDeclaredMethod("read", ByteBuffer::class.java, Integer.TYPE),
            Hook { param ->
                val now = tuning
                if (now.effect == Effect.OFF) return@Hook
                if (Thread.currentThread().name != THREAD_NAME) return@Hook
                val read = param.result as? Int ?: return@Hook
                if (read <= 0) return@Hook
                val buffer = param.args[0] as? ByteBuffer ?: return@Hook
                val record = param.thisObject as AudioRecord
                try {
                    callShaper.process(buffer, read, record.sampleRate, record.channelCount, now)
                } catch (e: Throwable) {
                    logger.error("voice changer failed", e)
                }
            },
        )
    }

    /** The call's own [Shaper], used only on Discord's recording thread. */
    private val callShaper = Shaper()

    /**
     * Applies a [Tuning] to 16-bit PCM, in place. It keeps its filters and delay lines between calls, so each stream
     * (the call, and [VoiceChangerSheet]'s Hear yourself test) has its own.
     */
    class Shaper {
        private var built: Tuning? = null
        private var builtRate = 0
        private var pitchShift: PitchShifter? = null
        private var phase = 0.0
        private var lowCut: Biquad? = null
        private var highCut: Biquad? = null
        private var echo: FloatArray? = null
        private var echoAt = 0

        fun process(buffer: ByteBuffer, bytes: Int, rate: Int, channels: Int, now: Tuning) {
            if (rate <= 0 || channels <= 0) return
            if (now !== built || rate != builtRate) prepare(now, rate)
            // AudioRecord writes native-order samples from index 0 and leaves the buffer's position alone.
            val samples = buffer.duplicate().order(ByteOrder.nativeOrder())
            samples.clear()
            val frames = bytes / (2 * channels)
            val step = 2.0 * Math.PI * now.robotHz / rate
            val wet = now.strength / 100f
            val gain = now.volume / 100f
            val drive = 1f + now.radioDrive / 100f * 5f
            val repeat = now.echoRepeat / 100f
            var f = 0
            while (f < frames) {
                val base = f * channels * 2
                // Mono mix of the frame; Discord records mono, so this is normally one sample.
                var x = 0f
                var c = 0
                while (c < channels) x += samples.getShort(base + 2 * c++) / 32768f
                x /= channels
                val changed = when (now.effect) {
                    Effect.PITCH -> pitchShift!!.process(x)
                    Effect.ROBOT -> {
                        phase += step
                        if (phase > 2.0 * Math.PI) phase -= 2.0 * Math.PI
                        (x * Math.sin(phase)).toFloat() * 1.4f
                    }
                    Effect.RADIO -> {
                        val band = highCut!!.process(lowCut!!.process(x)) * drive
                        band / (1f + Math.abs(band))
                    }
                    Effect.ECHO -> {
                        val line = echo!!
                        val back = line[echoAt]
                        line[echoAt] = x + back * repeat
                        echoAt = (echoAt + 1) % line.size
                        x + back * 0.6f
                    }
                    else -> x
                }
                val mixed = (x + (changed - x) * wet) * gain
                val out = (Math.max(-1f, Math.min(1f, mixed)) * 32767f).toInt().toShort()
                c = 0
                while (c < channels) samples.putShort(base + 2 * c++, out)
                f++
            }
        }

        private fun prepare(now: Tuning, rate: Int) {
            val sameRate = rate == builtRate
            val sameEcho = sameRate && built?.echoMs == now.echoMs && echo != null
            val samePitch = sameRate && built?.pitch == now.pitch && pitchShift != null
            built = now
            builtRate = rate
            if (!samePitch) pitchShift = PitchShifter(rate, Math.pow(2.0, now.pitch / 12.0).toFloat())
            if (lowCut == null || highCut == null || !sameRate) {
                lowCut = Biquad.highPass(rate, 400.0)
                highCut = Biquad.lowPass(rate, 2800.0)
            }
            if (!sameEcho) {
                echo = FloatArray(Math.max(1, rate * now.echoMs / 1000))
                echoAt = 0
            }
        }
    }

    /**
     * Delay-line pitch shifter: two read taps sweep through a short window at [ratio] times the write speed, crossfaded
     * so each tap is silent when it wraps around. Cheap enough for the audio thread (a few operations per sample).
     */
    private class PitchShifter(rate: Int, private val ratio: Float) {
        private val window = Math.max(64, (rate * 0.04f).toInt())
        private val buf = FloatArray(window * 2)
        private var write = 0
        private var delay = 0f

        fun process(x: Float): Float {
            buf[write] = x
            delay += 1f - ratio
            if (delay < 0f) delay += window
            if (delay >= window) delay -= window
            var other = delay + window / 2f
            if (other >= window) other -= window
            val y = tap(delay) * gain(delay) + tap(other) * gain(other)
            write = (write + 1) % buf.size
            return y
        }

        private fun gain(d: Float): Float {
            val s = Math.sin(Math.PI * d / window).toFloat()
            return s * s
        }

        private fun tap(d: Float): Float {
            var pos = write - d
            if (pos < 0f) pos += buf.size
            val i = pos.toInt() % buf.size
            val j = (i + 1) % buf.size
            val frac = pos - pos.toInt()
            // Reading one sample ahead of i is still in the past for d >= 1, and the gain is ~0 below that.
            return buf[i] + (buf[j] - buf[i]) * frac
        }
    }

    /** RBJ biquad filter. */
    private class Biquad(
        private val b0: Float,
        private val b1: Float,
        private val b2: Float,
        private val a1: Float,
        private val a2: Float,
    ) {
        private var x1 = 0f
        private var x2 = 0f
        private var y1 = 0f
        private var y2 = 0f

        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }

        companion object {
            private const val Q = 0.7071

            fun lowPass(rate: Int, hz: Double) = make(rate, hz, (1 - Math.cos(w(rate, hz))) / 2, 1 - Math.cos(w(rate, hz)))

            fun highPass(rate: Int, hz: Double) = make(rate, hz, (1 + Math.cos(w(rate, hz))) / 2, -(1 + Math.cos(w(rate, hz))))

            private fun w(rate: Int, hz: Double) = 2 * Math.PI * hz / rate

            /** A filter whose b0 and b2 are [outer] and whose b1 is [middle]. */
            private fun make(rate: Int, hz: Double, outer: Double, middle: Double): Biquad {
                val cos = Math.cos(w(rate, hz))
                val alpha = Math.sin(w(rate, hz)) / (2 * Q)
                val a0 = 1 + alpha
                return Biquad(
                    (outer / a0).toFloat(),
                    (middle / a0).toFloat(),
                    (outer / a0).toFloat(),
                    (-2 * cos / a0).toFloat(),
                    ((1 - alpha) / a0).toFloat(),
                )
            }
        }
    }
}
