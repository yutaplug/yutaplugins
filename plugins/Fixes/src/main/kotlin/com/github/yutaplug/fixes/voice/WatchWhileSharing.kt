package com.github.yutaplug.fixes.voice

import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.rtcconnection.RtcConnection
import com.discord.stores.StoreApplicationStreaming.ActiveApplicationStream
import com.discord.stores.StoreStream
import com.discord.stores.StoreVoiceParticipants
import com.discord.views.calls.VideoCallParticipantView.ParticipantData
import com.discord.widgets.voice.fullscreen.CallParticipant
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreen
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreenViewModel
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreenViewModel.DisplayMode
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreenViewModel.ViewState
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.updater.UpdaterUi
import java.lang.ref.WeakReference

/**
 * Part of [VoiceFix]: the others in a call while you share your screen, with their cameras and streams.
 *
 * Discord covers the call screen with "You're sharing your screen" for as long as you do. A button on that now takes
 * you to everyone in the call, and watching someone's stream there doesn't end yours ([SecondStream]).
 */
internal class WatchWhileSharing(private val patcher: FixPatcher, private val logger: Logger) {
    private val second: SecondStream = SecondStream(patcher, logger) { Utils.mainThread.post(redraw) }

    /** Whether the others are shown instead of the notice, until you stop sharing. */
    private var showOthers = false

    /** The open call screen, while you share. */
    private var screen: WeakReference<WidgetCallFullscreen>? = null

    private val redraw: Runnable = Runnable {
        if (second.shown != null) showOthers = true
        val open = screen?.get()?.takeIf { it.isAdded } ?: return@Runnable
        draw(open)
    }

    private val model = WidgetCallFullscreenViewModel::class.java
    private val lastState = model.getDeclaredField("mostRecentStoreState").apply { isAccessible = true }
    private val unfocus = model.getDeclaredMethod("clearFocusedVideoParticipant").apply { isAccessible = true }

    private val state = ViewState.Valid::class.java
    private val gridVisible = field("isVideoCallGridVisible")
    private val footer = field("showFooter")
    private val header = field("showHeader")
    private val volume = field("showStreamVolume")
    private val corner = field("pipParticipant")
    private val fixedControls = field("lockCallScreenControls")

    private fun field(name: String) = state.getDeclaredField(name).apply { isAccessible = true }

    fun start() {
        second.start()
        patchState()
        patchTiles()

        patcher.patch(
            WidgetCallFullscreen::class.java.getDeclaredMethod("configureGridUi", state),
            Hook { call ->
                val shown = call.args[0] as ViewState.Valid
                if (!shown.callModel.isStreaming) return@Hook
                try {
                    val open = call.thisObject as WidgetCallFullscreen
                    if (screen?.get() !== open) screen = WeakReference(open)
                    val binding = WidgetCallFullscreen.`access$getBinding$p`(open)
                    // Without anyone to show, the notice is still better than an empty screen.
                    if (gridVisible.getBoolean(shown)) binding.o.visibility = View.GONE else addButton(open, binding.o)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the others while you share your screen", e)
                }
            },
        )
        patcher.patch(
            model.getDeclaredMethod("requestStopWatchingStreamFromUserInput"),
            PreHook { call ->
                // Discord stops the stream it knows, which is yours while you share.
                val shown = (call.thisObject as WidgetCallFullscreenViewModel).viewState as? ViewState.Valid
                if (shown?.callModel?.isStreaming != true) return@PreHook
                call.result = null
                second.leave()
                unfocus.invoke(call.thisObject)
            },
        )
    }

    fun stop() {
        second.stop()
        Utils.mainThread.removeCallbacks(redraw)
        screen = null
        showOthers = false
    }

    /** Discord works out what's visible as it makes the screen's state, with nothing but the notice while you share. */
    private fun patchState() {
        patcher.patch(
            state.declaredConstructors.first { constructor ->
                constructor.parameterTypes.none { it.name == "kotlin.jvm.internal.DefaultConstructorMarker" }
            },
            Hook { call ->
                val made = call.thisObject as ViewState.Valid
                if (!made.callModel.isStreaming) {
                    showOthers = false
                    return@Hook
                }
                val watched = second.shown
                if (watched != null && watched.state == ActiveApplicationStream.State.ENDED &&
                    made.focusedParticipantKey != "${watched.stream.ownerId}--STREAM"
                ) {
                    second.leave()
                }
                val people = made.visibleVideoParticipants
                if (!showOthers || made.displayMode != DisplayMode.GRID || people.isEmpty()) return@Hook
                try {
                    val fading = !fixedControls.getBoolean(made)
                    gridVisible.setBoolean(made, true)
                    footer.setBoolean(made, !(made.isIdleFooter && fading))
                    header.setBoolean(made, !(made.isIdleHeader && fading))
                    volume.setBoolean(made, watched != null)
                    // Your camera is in the corner while you share, but it's already among the others now.
                    if (people.any { dataOf(it)?.b?.isMe == true }) corner.set(made, null)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the others while you share your screen", e)
                }
            },
        )
    }

    /** A tile per camera and stream. Discord makes them from the one stream it knows. */
    private fun patchTiles() {
        val tiles = model.declaredMethods.first { it.name == "createVideoGridEntriesForParticipant" }
        patcher.patch(
            tiles,
            PreHook { call ->
                val watched = second.shown ?: return@PreHook
                val person = call.args[0] as StoreVoiceParticipants.VoiceUser
                if (person.user.id != watched.stream.ownerId) return@PreHook
                call.args[ACTIVE_STREAM] = watched
                call.args[STREAM_QUALITY] = second.quality ?: RtcConnection.Quality.UNKNOWN
            },
        )
        patcher.patch(
            tiles,
            Hook { call ->
                val person = call.args[0] as StoreVoiceParticipants.VoiceUser
                if (!person.isMe) return@Hook
                val active = call.args[ACTIVE_STREAM] as ActiveApplicationStream?
                if (active?.stream?.ownerId != person.user.id) return@Hook
                // Your own stream has no picture here, only on everyone else's screen.
                @Suppress("UNCHECKED_CAST")
                val made = call.result as? List<CallParticipant> ?: return@Hook
                call.result = made.filter { dataOf(it)?.g != ParticipantData.Type.APPLICATION_STREAMING }
            },
        )
    }

    private fun dataOf(tile: CallParticipant): ParticipantData? =
        (tile as? CallParticipant.UserOrStreamParticipant)?.participantData

    /** Under Discord's Stop Sharing button, and like it. */
    private fun addButton(open: WidgetCallFullscreen, notice: ConstraintLayout) {
        if (notice.findViewWithTag<View>(BUTTON) != null) return
        val stop = WidgetCallFullscreen.`access$getBinding$p`(open).n
        val context = notice.context
        val label = context.getString(ThemeUi.resourceId("stream_show_all_participants", "string"))
        val button = UpdaterUi.button(context, label, UpdaterUi.Kind.PRIMARY) { showAll(open) }
        button.id = View.generateViewId()
        button.tag = BUTTON
        button.backgroundTintList = stop.backgroundTintList
        button.cornerRadius = stop.cornerRadius
        button.setTextColor(stop.textColors)
        button.typeface = stop.typeface
        button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, stop.textSize)
        button.setPadding(stop.paddingLeft, stop.paddingTop, stop.paddingRight, stop.paddingBottom)
        notice.addView(
            button,
            ConstraintLayout.LayoutParams(
                ConstraintLayout.LayoutParams.WRAP_CONTENT,
                ConstraintLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topToBottom = stop.id
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            },
        )
        stop.layoutParams = (stop.layoutParams as ConstraintLayout.LayoutParams).apply {
            bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            bottomToTop = button.id
        }
    }

    private fun showAll(open: WidgetCallFullscreen) {
        showOthers = true
        // With people without video hidden, there may be nobody left to show.
        val settings = StoreStream.getMediaSettings()
        if (settings.voiceConfigurationBlocking.voiceParticipantsHidden) settings.updateVoiceParticipantsHidden(false)
        draw(open)
    }

    private fun draw(open: WidgetCallFullscreen) {
        try {
            val calls = WidgetCallFullscreen.`access$getViewModel$p`(open)
            val last = lastState.get(calls) as WidgetCallFullscreenViewModel.StoreState? ?: return
            calls.handleStoreState(last)
        } catch (e: Throwable) {
            logger.error("Couldn't redraw the call screen", e)
        }
    }

    private companion object {
        const val BUTTON = "fixesShowOthers"

        // createVideoGridEntriesForParticipant's arguments.
        const val ACTIVE_STREAM = 2
        const val STREAM_QUALITY = 3
    }
}
