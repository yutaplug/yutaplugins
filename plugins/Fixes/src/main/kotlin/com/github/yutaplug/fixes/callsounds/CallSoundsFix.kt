package com.github.yutaplug.fixes.callsounds

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.stores.StoreStream
import com.discord.utilities.media.AppSound
import com.discord.utilities.media.AppSoundManager
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.activities.ActivityApi
import com.github.yutaplug.fixes.activities.ActivityInstance
import com.github.yutaplug.fixes.activities.ActivityInstances
import rx.Subscription

/**
 * The sounds newer Discord has in calls and activities and 126.21 doesn't. Discord's own (joining, muting, streams and
 * so on) are still the same files in newer Discord, so they stay.
 */
internal class CallSoundsFix :
    Fix(
        "CallSounds",
        "Newer call sounds",
        "Plays newer Discord's sounds when you turn your camera on or off, when you leave a call, and when an activity " +
            "starts or ends or people join and leave it.",
    ) {
    private val camera = FixOption("callSoundsCamera", "Camera", "When you turn your camera on or off in a call.", true)
    private val leaving = FixOption(
        "callSoundsLeaving",
        "Leaving a call",
        "Newer Discord's own sound for when you leave, instead of the one for others leaving.",
        true,
    )
    private val activities = FixOption(
        "callSoundsActivities",
        "Activities",
        "When an activity starts in your call, and when yours ends or someone joins or leaves it.",
        true,
    )

    override val fixOptions get() = listOf(camera, leaving, activities)

    /** Read each time a sound would play. */
    override fun onOptionChanged(option: FixOption) {}

    private var player: SoundPlayer? = null
    private val subscriptions = ArrayList<Subscription>()

    private var cameraOn: Boolean? = null

    @Volatile private var leftAt = -REPEAT_MS

    // Main thread: the call you're in with who's in each of its activities, and your activity in a chat.
    private var callId = 0L
    private var inCall: Map<String, Set<Long>> = emptyMap()
    private var chatActivity: String? = null
    private var chatPeople: Set<Long>? = null

    private val onInstance: (ActivityInstance) -> Unit = { follow(it) }

    override fun start(context: Context) {
        player = SoundPlayer(context.applicationContext ?: context, resources, logger)
        leaveSound()

        subscriptions += StoreStream.getMediaEngine().getSelectedVideoInputDevice().subscribe { cameraChanged(this != null) }

        ActivityInstances.start(id)
        ActivityInstances.listeners.add(onInstance)
        subscriptions += StoreStream.getVoiceChannelSelected().observeSelectedVoiceChannelId().subscribe {
            Utils.mainThread.post { enterCall(currentCall()) }
        }
    }

    override fun stop(context: Context) {
        for (subscription in subscriptions) subscription.unsubscribe()
        subscriptions.clear()
        ActivityInstances.listeners.remove(onInstance)
        ActivityInstances.stop(id)
        player?.stop()
        player = null
        cameraOn = null
        callId = 0L
        inCall = emptyMap()
        chatActivity = null
        chatPeople = null
    }

    private fun play(option: FixOption, sound: CallSound?) {
        if (sound != null && isOptionOn(option)) player?.play(sound)
    }

    private fun currentCall(): Long = StoreStream.getVoiceChannelSelected().selectedVoiceChannelId

    /** Leaving with the camera on makes no camera sound: Discord turns it off once you're out of the call. */
    private fun cameraChanged(on: Boolean) {
        val before = cameraOn
        cameraOn = on
        if (before == null || before == on || currentCall() == 0L) return
        play(camera, if (on) CallSound.CAMERA_ON else CallSound.CAMERA_OFF)
    }

    /**
     * Discord plays the same sound for you and for others leaving, yours from its stores' thread and the others' from
     * the main one. A theme's sound for it (the Themes plugin gives the file itself, which starts at 0, unlike one in
     * the APK) is kept, unless the theme also has one for leaving yourself.
     */
    private fun leaveSound() {
        val leaveId = Utils.getResId("user_leave", "raw")
        patcher.patch(
            AppSoundManager::class.java.getDeclaredMethod("play", AppSound::class.java),
            PreHook { call ->
                if ((call.args[0] as AppSound).resId != leaveId || !isOptionOn(leaving)) return@PreHook
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    // You leaving, counted once more as one person less in the call.
                    if (SystemClock.elapsedRealtime() - leftAt < REPEAT_MS && currentCall() == 0L) call.result = null
                    return@PreHook
                }
                val themed = Utils.appContext.resources.openRawResourceFd(leaveId).use { it.startOffset == 0L }
                if (themed && player?.themed(CallSound.DISCONNECT) == null) return@PreHook
                leftAt = SystemClock.elapsedRealtime()
                call.result = null
                play(leaving, CallSound.DISCONNECT)
            },
        )
    }

    /** What's already running in a call you join makes no sound. */
    private fun enterCall(channelId: Long) {
        if (channelId == callId) return
        callId = channelId
        inCall = if (channelId == 0L) emptyMap() else ActivityInstances.inChannel(channelId).associate { it.compositeId to it.userIds.toSet() }
    }

    private fun follow(instance: ActivityInstance) {
        if (player == null) return
        enterCall(currentCall())
        val me = StoreStream.getUsers().me.id
        val people = instance.userIds.toSet()
        if (callId != 0L && instance.channelId == callId) {
            val before = inCall
            inCall = if (people.isEmpty()) before - instance.compositeId else before + (instance.compositeId to people)
            play(activities, ActivityChange.inCall(before, inCall, me))
            return
        }
        // In a chat: only while it's played here, not on your other devices. A reconnect changes this app's session.
        val before = if (chatActivity == instance.compositeId) chatPeople else null
        val playing = people.contains(me) && (before != null || ActivityApi.sessionId().let { it != null && it in instance.sessionIds })
        if (before == null && !playing) return
        chatActivity = if (playing) instance.compositeId else null
        chatPeople = if (playing) people else null
        play(activities, ActivityChange.inChat(before, chatPeople))
    }

    private companion object {
        const val REPEAT_MS = 1500L
    }
}
