package com.github.yutaplug.fixes.voice

import android.content.Context
import android.content.res.Resources
import android.os.Build
import androidx.fragment.app.Fragment
import co.discord.media_engine.SoundshareAudioSource
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.rtcconnection.RtcConnection
import com.discord.rtcconnection.mediaengine.MediaEngineConnection
import com.discord.rtcconnection.socket.io.Payloads
import com.discord.utilities.display.DisplayUtils
import com.discord.widgets.voice.stream.StreamNavigator
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher

/**
 * Part of [VoiceFix]: newer Discord's screen share quality, the resolution and frame rate of your stream. 126.21 always
 * streams at most 1280×720 at 30 FPS (its media sink ladder, `b.a.q.f`).
 *
 * - Starting a share (`StreamNavigator.requestStartStream`, behind every Share Your Screen button) first asks for the
 *   quality in [StreamSettingsSheet], unless [ASK] is off; the pick is saved as the new default. It offers newer
 *   Discord's three stream modes, or every quality with [ADVANCED] on.
 * - 126.21 always shares the sound of the phone's apps (Android 10 and newer). With [AUDIO] off it sends silence.
 * - The stream connection's encoder (`MediaEngineConnectionLegacy.m`, which sets the native `setEncodingQuality`) gets
 *   the picked size, frame rate and a bitrate to match. Discord lowers it on its own when viewers want less: such a
 *   lower step is kept, only Discord's top step is replaced.
 * - The screen capturer (`b.a.q.m0.b`) captures at that size, never above the screen's own.
 * - The stream's details sent to the voice server (opcode 12) say the picked maximum, so viewers' apps size it right.
 *
 * Its options are on Voice and video calls' options page, and are read each time they're used.
 */
internal class ScreenShareQuality(
    private val patcher: FixPatcher,
    private val logger: Logger,
    private val settings: SettingsAPI,
    private val icons: Resources?,
) {
    /** Set while the share is started again after the picker, so it isn't asked twice. */
    private var picked = false

    /** Set while 126.21 builds the stream connection's details for the voice server. */
    private val describingStream = ThreadLocal<Boolean>()

    fun start() {
        patchPicker()
        patchEncoder()
        patchCapture()
        if (CAN_SHARE_AUDIO) patchAudio()
        patchStreamDetails()
    }

    fun stop() {
        picked = false
        if (CAN_SHARE_AUDIO) silence.invoke(null, false)
    }

    private fun asking() = settings.getBool(ASK.key, ASK.default)

    private fun choiceOf(choice: FixChoice) = settings.getString(choice.key, choice.default)

    // region what was picked

    /** The picked size as Discord's ladder writes it: long side first ("Source" is the screen's own). */
    private fun pickedSize(context: Context?): Pair<Int, Int> {
        val value = choiceOf(RESOLUTION)
        if (value == SOURCE) {
            val screen = context?.let { DisplayUtils.getScreenSize(it) }
            if (screen != null && screen.width() > 0 && screen.height() > 0) {
                return Pair(Math.max(screen.width(), screen.height()), Math.min(screen.width(), screen.height()))
            }
            return Pair(1920, 1080)
        }
        val height = value.toIntOrNull() ?: DISCORD_HEIGHT
        // 16:9, rounded to an even width (480p is 854 wide).
        val width = (height * 16 + 8) / 9 and 1.inv()
        return Pair(width, height)
    }

    private fun pickedFps(): Int = choiceOf(FRAME_RATE).toIntOrNull() ?: DISCORD_FPS

    /**
     * Discord's 720p30 bitrate, grown with the pixels per second, a little less than linearly (like newer Discord's
     * presets: about 7 Mbps for 1080p60), and capped for phones' uploads.
     */
    private fun bitrateFor(width: Int, height: Int, fps: Int, discordMax: Int): Int {
        val scale = (width.toDouble() * height * fps) / (DISCORD_WIDTH.toDouble() * DISCORD_HEIGHT * DISCORD_FPS)
        val rate = (Math.max(discordMax, DISCORD_BITRATE) * Math.pow(scale, 0.7)).toInt()
        return Math.max(MIN_BITRATE, Math.min(MAX_BITRATE, rate))
    }

    // endregion

    // region picker

    private fun patchPicker() {
        patcher.patch(
            StreamNavigator::class.java.getDeclaredMethod("requestStartStream", Fragment::class.java),
            PreHook { call ->
                if (picked || !asking()) return@PreHook
                val fragment = call.args[0] as? Fragment ?: return@PreHook
                if (!fragment.isAdded) return@PreHook
                try {
                    showPicker(fragment)
                    call.result = null
                } catch (error: Throwable) {
                    // Without the picker, the share starts with the saved quality.
                    logger.error("Couldn't show the screen share quality picker", error)
                }
            },
        )
    }

    private fun showPicker(fragment: Fragment) {
        val resolution = choiceOf(RESOLUTION)
        val fps = choiceOf(FRAME_RATE)
        val offered = if (settings.getBool(ADVANCED.key, ADVANCED.default)) EVERY_QUALITY else STREAM_MODES
        var selected = offered.indexOfFirst { it.resolution == resolution && it.fps == fps }
        var modes = offered
        if (selected < 0) {
            // Picked in the settings, or from the whole list before.
            val custom = StreamSettingsSheet.Mode("Custom", qualityName(resolution, fps), null, resolution, fps)
            modes = listOf(custom) + offered
            selected = 0
        }
        val audio = if (CAN_SHARE_AUDIO) settings.getBool(AUDIO.key, AUDIO.default) else null
        val ask = StreamSettingsSheet.Ask(modes, selected, audio, icons) { mode, withAudio ->
            settings.setString(RESOLUTION.key, mode.resolution)
            settings.setString(FRAME_RATE.key, mode.fps)
            if (withAudio != null) settings.setBool(AUDIO.key, withAudio)
            startSharing(fragment)
        }
        StreamSettingsSheet(ask).show(fragment.parentFragmentManager, "FixesScreenShareQuality")
    }

    private fun startSharing(fragment: Fragment) {
        if (!fragment.isAdded) {
            Utils.showToast("Tap Share Your Screen again to start")
            return
        }
        picked = true
        try {
            StreamNavigator.requestStartStream(fragment)
        } finally {
            picked = false
        }
    }

    // endregion

    // region encoder and capture

    private fun patchEncoder() {
        val connection = Class.forName("b.a.q.m0.c.e")
        val typeOf = connection.getDeclaredMethod("getType")
        patcher.patch(
            connection.getDeclaredMethod("m", MediaEngineConnection.b::class.java),
            PreHook { call ->
                try {
                    if (typeOf.invoke(call.thisObject) != MediaEngineConnection.Type.STREAM) return@PreHook
                    val wanted = call.args[0] as MediaEngineConnection.b
                    call.args[0] = streamQuality(wanted)
                } catch (error: Throwable) {
                    logger.error("Couldn't set the screen share quality", error)
                }
            },
        )
    }

    /** [wanted] (Discord's step for the stream) with the picked quality, unless Discord asked for less than it. */
    private fun streamQuality(wanted: MediaEngineConnection.b): MediaEngineConnection.b {
        val (pickedWidth, pickedHeight) = pickedSize(Utils.appContext)
        val fps = pickedFps()
        // Discord's top step is its 720p limit; a lower step means viewers want less, which is kept when it's lower.
        val top = wanted.c >= DISCORD_WIDTH || wanted.d >= DISCORD_HEIGHT
        val width = if (top || pickedWidth < wanted.c) pickedWidth else wanted.c
        val height = if (top || pickedHeight < wanted.d) pickedHeight else wanted.d
        val frames = if (wanted.f >= DISCORD_FPS || fps < wanted.f) fps else wanted.f
        val maxBitrate = bitrateFor(width, height, frames, wanted.b)
        return MediaEngineConnection.b(Math.min(wanted.a, maxBitrate), maxBitrate, width, height, Math.min(wanted.e, frames), frames)
    }

    private fun patchCapture() {
        val capturer = Class.forName("b.a.q.m0.b")
        val adjust = PreHook { call ->
            try {
                val (width, height) = capturedSize(call.args[0] as Int, call.args[1] as Int)
                call.args[0] = width
                call.args[1] = height
                val fps = call.args[2] as Int
                if (fps > 0) call.args[2] = if (fps >= DISCORD_FPS) pickedFps() else Math.min(fps, pickedFps())
            } catch (error: Throwable) {
                logger.error("Couldn't set the screen capture size", error)
            }
        }
        val ints = arrayOf<Class<*>>(Integer.TYPE, Integer.TYPE, Integer.TYPE)
        patcher.patch(capturer, "startCapture", ints, adjust)
        patcher.patch(capturer, "changeCaptureFormat", ints, adjust)
    }

    /** Silences or restores the shared sound as each capture starts. Nothing else in Discord uses this switch. */
    private fun patchAudio() {
        patcher.patch(
            Class.forName("b.a.q.m0.b"),
            "startCapture",
            arrayOf(Integer.TYPE, Integer.TYPE, Integer.TYPE),
            PreHook { silence.invoke(null, !settings.getBool(AUDIO.key, AUDIO.default)) },
        )
    }

    /** Discord's setter for the flag its sound capture checks before sending each piece. */
    private val silence by lazy {
        SoundshareAudioSource::class.java.getDeclaredMethod("access\$setMicrophoneMute\$cp", java.lang.Boolean.TYPE)
    }

    /**
     * The capture size for a request of [width]×[height]. The capturer only uses the long side (it keeps the screen's
     * shape), so only that changes: the picked one at Discord's top, never above the screen's.
     */
    private fun capturedSize(width: Int, height: Int): Pair<Int, Int> {
        val asked = Math.max(width, height)
        val (pickedLong, _) = pickedSize(Utils.appContext)
        val screen = DisplayUtils.getScreenSize(Utils.appContext)
        val screenLong = Math.max(screen.width(), screen.height())
        var long = if (asked >= DISCORD_WIDTH || pickedLong < asked) pickedLong else asked
        if (screenLong > 0) long = Math.min(long, screenLong)
        return if (width >= height) Pair(long, height * long / Math.max(1, asked)) else Pair(width * long / Math.max(1, asked), long)
    }

    // endregion

    // region stream details

    private fun patchStreamDetails() {
        val listener = Class.forName("b.a.q.b0")
        val owner = listener.getDeclaredField("a").apply { isAccessible = true }
        val streamKey = RtcConnection::class.java.getDeclaredField("d0").apply { isAccessible = true }
        val onVideo = listener.declaredMethods.first { it.name == "onVideo" }
        patcher.patch(
            onVideo,
            PreHook { call ->
                val connection = owner.get(call.thisObject) as? RtcConnection ?: return@PreHook
                if (streamKey.get(connection) != null) describingStream.set(true)
            },
        )
        patcher.patch(onVideo, Hook { describingStream.remove() })

        // Payloads.Stream(type, rid, maxFrameRate, quality, ssrc, rtxSsrc, maxResolution, active, maxBitrate)
        val details = Payloads.Stream::class.java.declaredConstructors.first { it.parameterTypes.size == 9 }
        patcher.patch(
            details,
            PreHook { call ->
                if (describingStream.get() != true) return@PreHook
                val (width, height) = pickedSize(Utils.appContext)
                val fps = pickedFps()
                call.args[2] = fps
                val old = call.args[6] as? Payloads.Stream.MaxResolution
                call.args[6] = Payloads.Stream.MaxResolution(old?.type ?: Payloads.ResolutionType.Fixed, width, height)
            },
        )
    }

    // endregion

    companion object {
        private const val SOURCE = "source"

        // Shown on Voice and video calls' options page (VoiceFix's fixOptions and fixChoices).
        val ASK = FixOption(
            "screenShareAsk",
            "Ask screen share quality",
            "Choose the stream mode each time you share your screen. When off, the resolution and frame rate below " +
                "are used.",
            true,
        )

        val ADVANCED = FixOption(
            "screenShareAdvanced",
            "Advanced screen share quality",
            "When it asks, list every resolution and frame rate instead of Discord's three stream modes.",
            false,
        )

        val AUDIO = FixOption(
            "screenShareAudio",
            "Share app audio",
            "Send the sound of your phone's apps with your screen. Changes apply to the next screen share.",
            true,
        )

        /** Android lets apps capture other apps' sound since version 10. */
        val CAN_SHARE_AUDIO = Build.VERSION.SDK_INT >= 29

        val RESOLUTION = FixChoice(
            "screenShareResolution",
            "Screen share resolution",
            "The most your screen share sends. Higher looks sharper but uses more data and battery.",
            listOf("Source" to SOURCE, "1440p" to "1440", "1080p" to "1080", "720p" to "720", "480p" to "480"),
            "720",
        )

        val FRAME_RATE = FixChoice(
            "screenShareFrameRate",
            "Screen share frame rate",
            "Frames per second of your screen share. 60 is smoother for games and videos.",
            listOf("60 FPS" to "60", "30 FPS" to "30", "15 FPS" to "15"),
            "30",
        )

        /** 126.21's stream limit, `b.a.q.f`: 1280×720 at 30 FPS, up to 2.5 Mbps. */
        private const val DISCORD_WIDTH = 1280
        private const val DISCORD_HEIGHT = 720
        private const val DISCORD_FPS = 30
        private const val DISCORD_BITRATE = 2_500_000

        private const val MIN_BITRATE = 600_000
        private const val MAX_BITRATE = 8_000_000

        private fun qualityName(resolution: String, fps: String) = "${RESOLUTION.labelOf(resolution)} · $fps FPS"

        /** Newer Discord's stream modes, as it words them. */
        private val STREAM_MODES = listOf(
            StreamSettingsSheet.Mode(
                "Default",
                "Balanced quality and performance (720p, 30fps)",
                "ic_stream_default",
                "720",
                "30",
            ),
            StreamSettingsSheet.Mode(
                "Performance",
                "Optimized for slower devices (480p, 30fps)",
                "ic_stream_performance",
                "480",
                "30",
            ),
            StreamSettingsSheet.Mode(
                "High Quality",
                "For video and gaming (1080p, 60fps)",
                "ic_stream_quality",
                "1080",
                "60",
            ),
        )

        /** Every quality worth picking, the highest first. */
        private val EVERY_QUALITY = listOf(
            SOURCE to "60",
            SOURCE to "30",
            "1440" to "60",
            "1080" to "60",
            "1080" to "30",
            "720" to "60",
            "720" to "30",
            "480" to "30",
            "480" to "15",
        ).map { (resolution, fps) ->
            StreamSettingsSheet.Mode(qualityName(resolution, fps), null, null, resolution, fps)
        }
    }
}
