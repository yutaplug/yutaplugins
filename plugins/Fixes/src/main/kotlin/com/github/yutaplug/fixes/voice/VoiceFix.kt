package com.github.yutaplug.fixes.voice

import android.content.Context
import com.aliucord.Utils
import com.aliucord.api.CommandsAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.channellist.ChannelListParts
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.Collections
import java.util.WeakHashMap

/**
 * Voice and video calls with Discord's current voice protocol: voice gateway v8, end-to-end encryption (DAVE) and
 * the rtpsize transport encryption modes. Discord 126.21's voice engine is left as it is behind a local UDP [Relay];
 * [VoiceGateway] does the protocol work on the app's own voice gateway socket (b.a.q.n0.a).
 */
internal class VoiceFix :
    Fix(
        "DaveVoice",
        "Voice and video calls",
        "Makes voice calls, server voice channels, camera video and screen sharing work again, with the " +
            "end-to-end encryption (DAVE) Discord now requires. Also adds the soundboard (its button is in the call " +
            "controls) and voice channel statuses (set yours by tapping the channel name at the top of the call " +
            "screen). Pinch to zoom into a camera or screen share that fills the call screen. When you start sharing " +
            "your screen it asks for the quality (up to your screen's own resolution and 60 FPS, instead of always 720p " +
            "at 30) and whether to share your apps' sound. While you share, you can still see the others in the call " +
            "and watch their streams. The voice overlay's menu can deafen you, share your screen and shows everyone " +
            "in the call. /davevoice shows the connection status. Its " +
            "options are in Discord's Voice & Video settings too.",
    ) {
    private var channelStatus: ChannelStatus? = null
    private var soundboard: Soundboard? = null
    private var screenShare: ScreenShareQuality? = null
    private var callSwipe: CallSwipe? = null
    private var swipeDown: SwipeDownToClose? = null
    private var pinchZoom: PinchZoom? = null
    private var wholeCamera: WholeCamera? = null
    private var floatingCamera: FloatingCamera? = null
    private var muteSync: MuteSync? = null
    private var watching: WatchWhileSharing? = null

    override val fixOptions: List<FixOption>
        get() = listOfNotNull(
            ScreenShareQuality.ASK,
            ScreenShareQuality.ADVANCED,
            ScreenShareQuality.AUDIO.takeIf { ScreenShareQuality.CAN_SHARE_AUDIO },
            CameraQuestion.ASK,
            MuteSync.SYNC,
            CallSwipe.OPEN,
            SwipeDownToClose.CLOSE,
            WholeCamera.FILL,
            FloatingCamera.SHOW,
            FloatingCamera.OVER_APPS,
        )
    override val fixChoices
        get() = listOfNotNull(
            Microphone.CHOICE.takeIf { Microphone.CAN_CHOOSE },
            ScreenShareQuality.RESOLUTION,
            ScreenShareQuality.FRAME_RATE,
        )

    override val fixActions
        get() = listOf(
            FixAction(
                "Voice changer",
                "Changes how you sound to others in calls.",
                shows = {
                    VoiceChanger.load(settings)
                    VoiceChanger.tuning.title()
                },
            ) { context ->
                val manager = ChannelListParts.activityOf(context)?.supportFragmentManager
                if (manager != null) VoiceChangerSheet.show(manager, settings, resources) { refreshOptionsPage() }
            },
            FixAction(
                "Voice overlay buttons",
                "Which buttons the voice overlay's menu has.",
                shows = { OverlayButton.summary(settings) },
            ) { context ->
                Utils.openPageWithProxy(context, OverlayButtonsPage(this) { refreshOptionsPage() })
            },
        )

    // The options are read each time they're used: restarting would drop a call for nothing.
    override fun onOptionChanged(option: FixOption) {
        when (option.key) {
            WholeCamera.FILL.key -> wholeCamera?.refresh()
            FloatingCamera.SHOW.key -> floatingCamera?.apply()
            MuteSync.SYNC.key -> muteSync?.optionChanged()
            FloatingCamera.OVER_APPS.key -> {
                if (isOptionOn(option)) FloatingCamera.askToDrawOver(Utils.appContext)
                floatingCamera?.apply()
            }
        }
    }

    override fun onChoiceChanged(choice: FixChoice) {
        if (choice.key == Microphone.CHOICE.key) Microphone.changed(settings)
    }

    private val gateways: MutableMap<b.a.q.n0.a, VoiceGateway> = Collections.synchronizedMap(WeakHashMap())
    private val connecting = ThreadLocal<Boolean>()

    private fun gateway(socket: b.a.q.n0.a): VoiceGateway =
        synchronized(gateways) { gateways.getOrPut(socket) { VoiceGateway(socket) } }

    override fun start(context: Context) {
        val socketClass = b.a.q.n0.a::class.java

        // Voice gateway v8 instead of v5: the connect method builds the URL with "?v=5".
        patcher.patch(socketClass.getDeclaredMethod("e"), PreHook { connecting.set(true) })
        patcher.patch(socketClass.getDeclaredMethod("e"), Hook { connecting.set(false) })
        patcher.patch(
            Request.a::class.java.getDeclaredMethod("f", String::class.java),
            PreHook { param ->
                val url = param.args[0] as? String ?: return@PreHook
                if (connecting.get() == true && url.endsWith("?v=5")) {
                    param.args[0] = url.substring(0, url.length - 4) + "?v=8"
                }
            },
        )

        patcher.patch(
            socketClass.getDeclaredMethod("onMessage", WebSocket::class.java, String::class.java),
            PreHook { param ->
                val text = param.args[1] as? String ?: return@PreHook
                val rewritten = gateway(param.thisObject as b.a.q.n0.a).onText(text)
                if (rewritten == null) param.result = null else param.args[1] = rewritten
            },
        )

        patcher.patch(
            WebSocketListener::class.java.getDeclaredMethod("onMessage", WebSocket::class.java, ByteString::class.java),
            PreHook { param ->
                val socket = param.thisObject as? b.a.q.n0.a ?: return@PreHook
                val bytes = (param.args[1] as ByteString).l()
                gateway(socket).onBinary(bytes.copyOf())
            },
        )

        patcher.patch(
            socketClass.getDeclaredMethod("n", Int::class.javaPrimitiveType, Any::class.java),
            PreHook { param ->
                val socket = param.thisObject as b.a.q.n0.a
                try {
                    if (gateway(socket).outgoing(param.args[0] as Int, param.args[1])) param.result = null
                } catch (e: Throwable) {
                    VoiceGateway.logger.error("sending op ${param.args[0]} failed", e)
                }
            },
        )

        // Connection closed for good: stop the relay.
        val cleanup = Hook { param ->
            synchronized(gateways) { gateways.remove(param.thisObject as b.a.q.n0.a) }?.close()
        }
        patcher.patch(socketClass.getDeclaredMethod("c"), cleanup)
        patcher.patch(
            socketClass.getDeclaredMethod(
                "f",
                Boolean::class.javaPrimitiveType,
                Int::class.javaObjectType,
                String::class.java,
            ),
            cleanup,
        )

        plugin.commandsApi.registerCommand(COMMAND, "Show the voice connection and end-to-end encryption status") {
            val list = synchronized(gateways) { ArrayList(gateways.values) }
            val text = if (list.isEmpty()) {
                "Not in a call."
            } else {
                Microphone.status() + "\n\n" + list.joinToString("\n\n") { it.status() }
            }
            CommandsAPI.CommandResult("```\n$text\n```", null, false)
        }

        H265Decoder.patch(patcher)

        Microphone.load(settings)
        Microphone.start(patcher, logger)
        VoiceChanger.load(settings)
        VoiceChanger.patch(patcher, logger)

        channelStatus = ChannelStatus(patcher, logger).also { it.start() }
        soundboard = Soundboard(patcher, logger, resources, settings).also { it.start() }
        screenShare = ScreenShareQuality(patcher, logger, settings, resources).also { it.start() }
        watching = WatchWhileSharing(patcher, logger).also { it.start() }
        OverlayMenu(patcher, logger, settings).start()
        CameraQuestion(patcher, settings).start()
        val camera = WholeCamera(patcher, settings).also { it.start() }
        wholeCamera = camera
        floatingCamera = FloatingCamera(patcher, logger, settings, camera::focused).also { it.start() }
        val inCalls = listOf(WholeCamera.FILL, FloatingCamera.SHOW)
        CallMenuSwitches(patcher, settings, inCalls, ::onOptionChanged).start()
        VoicePageOptions(patcher, settings, ::onOptionChanged, ::onChoiceChanged).start()
        val zoom = PinchZoom(patcher).also { it.start() }
        pinchZoom = zoom
        swipeDown = SwipeDownToClose(patcher, settings, zoom::isZoomed).also { it.start() }
        muteSync = MuteSync(patcher, logger, settings).also { it.start() }
        callSwipe = CallSwipe(patcher, settings).also { it.start() }
    }

    override fun stop(context: Context) {
        Microphone.stop()
        muteSync?.stop()
        muteSync = null
        channelStatus?.stop()
        channelStatus = null
        soundboard?.stop()
        soundboard = null
        screenShare?.stop()
        screenShare = null
        watching?.stop()
        watching = null
        callSwipe?.stop()
        callSwipe = null
        swipeDown?.stop()
        swipeDown = null
        pinchZoom?.stop()
        pinchZoom = null
        wholeCamera?.stop()
        wholeCamera = null
        floatingCamera?.stop()
        floatingCamera = null
        plugin.commandsApi.unregisterCommand(COMMAND)
        val list = synchronized(gateways) { ArrayList(gateways.values).also { gateways.clear() } }
        for (g in list) g.close()
    }

    private companion object {
        const val COMMAND = "davevoice"
    }
}
