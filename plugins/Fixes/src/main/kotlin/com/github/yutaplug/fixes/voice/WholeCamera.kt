package com.github.yutaplug.fixes.voice

import android.content.res.Configuration
import android.view.View
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.PreHook
import com.discord.views.calls.VideoCallParticipantView.ParticipantData
import com.discord.widgets.voice.fullscreen.CallParticipant
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreen
import com.discord.widgets.voice.fullscreen.grid.VideoCallGridAdapter
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher
import org.webrtc.RendererCommon.ScalingType
import java.lang.ref.WeakReference

/**
 * Part of [VoiceFix]: the other person's whole camera picture in a call of two.
 *
 * Discord fits a camera to the screen only while its person is focused, and crops everyone else's to fill their tile.
 * In a call of two the other person has the whole screen but can't be focused, so a sideways camera on an upright
 * phone lost most of its width and the rest was enlarged until it looked blurry. Here they're laid out as if focused,
 * or, with [FILL] on and the phone held sideways, left to fill the screen.
 *
 * It's done on the way to the screen, not in the call screen's state: Discord keeps that when the phone is turned, and
 * shows it again in the new screen. [FILL] is also behind the call's ⋮ button ([CallMenuSwitches]).
 */
internal class WholeCamera(private val patcher: FixPatcher, private val settings: SettingsAPI) {
    /** How the phone is held. Turning it makes a new call screen, so this is only read then. */
    private var sideways = false

    /** The grid of the open call screen, and who it was last given, before any change made here. */
    private var grid: WeakReference<VideoCallGridAdapter>? = null
    private var people: List<CallParticipant> = emptyList()

    fun start() {
        patcher.patch(
            WidgetCallFullscreen::class.java.getDeclaredMethod("onViewBound", View::class.java),
            PreHook { call ->
                val held = (call.args[0] as View).resources.configuration.orientation
                sideways = held == Configuration.ORIENTATION_LANDSCAPE
            },
        )
        patcher.patch(
            VideoCallGridAdapter::class.java.getDeclaredMethod("setData", List::class.java),
            PreHook { call ->
                @Suppress("UNCHECKED_CAST")
                val given = call.args[0] as List<CallParticipant>
                if (grid?.get() !== call.thisObject) grid = WeakReference(call.thisObject as VideoCallGridAdapter)
                people = given
                val person = onlyCamera(given) ?: return@PreHook
                if (!sideways || !fills()) call.args[0] = listOf(CallParticipant.UserOrStreamParticipant(whole(person)))
            },
        )
    }

    fun stop() {
        grid = null
        people = emptyList()
    }

    private fun fills() = settings.getBool(FILL.key, FILL.default)

    /** The other person, when their camera is all there is to see. */
    private fun onlyCamera(people: List<CallParticipant>): ParticipantData? {
        val only = people.singleOrNull() as? CallParticipant.UserOrStreamParticipant
        val person = only?.participantData ?: return null
        // Screen shares are always shown whole, and your own camera only gets here while you're alone.
        return if (person.i || person.g != ParticipantData.Type.DEFAULT || person.b.isMe) null else person
    }

    /** Lays the same people out again, after [FILL] changed. */
    fun refresh() {
        grid?.get()?.setData(people)
    }

    /** The person in front on the call screen: the focused one, or the only one there. */
    fun focused(): Long? {
        val shown = people.mapNotNull { (it as? CallParticipant.UserOrStreamParticipant)?.participantData }
        return (shown.firstOrNull { it.i } ?: shown.singleOrNull())?.b?.user?.id
    }

    private fun whole(person: ParticipantData) = ParticipantData(
        person.b,
        person.c,
        ScalingType.SCALE_ASPECT_FIT,
        ScalingType.SCALE_ASPECT_FIT,
        person.f,
        person.g,
        person.h,
        true, // focused
        person.j,
    )

    companion object {
        val FILL = FixOption(
            "callFillSideways",
            "Fill the screen when sideways",
            "In a call of two, the other person's camera fills the whole screen while you hold your phone sideways, " +
                "like in newer Discord. Parts of it are cut off, most of it if their camera is upright. Otherwise " +
                "you always see their whole camera. This is in the call's ⋮ menu too.",
            false,
        )
    }
}
