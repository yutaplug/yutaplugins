package com.github.yutaplug.fixes.bluetoothcalls

import android.bluetooth.BluetoothProfile
import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.rtcconnection.audio.DiscordAudioManager
import com.discord.rtcconnection.audio.DiscordAudioManager.AudioDevice
import com.discord.rtcconnection.audio.DiscordAudioManager.DeviceTypes
import com.github.yutaplug.fixes.Fix

/**
 * Plays calls on Bluetooth headphones the way music plays. Discord opens the headset's call link (SCO), which carries
 * the headset's microphone too but sounds like a phone call. Here that link stays closed and Android leaves call mode,
 * so the sound goes over the music link (A2DP) and the phone's own microphone is used.
 *
 * Only while a call plays on Bluetooth headphones that are connected for music. Discord still thinks it's in call mode
 * (its field D), so choosing another output works as always, and that one gets Android's call mode back.
 */
internal class BluetoothCallsFix :
    Fix(
        "FixBluetoothAudioQuality",
        "Bluetooth call quality",
        "Calls on Bluetooth headphones sound as good as music instead of like a phone call. Your phone's own " +
            "microphone is used then, not the one in the headphones. Wired earphones and the speaker aren't changed.",
    ) {
    private val main = Handler(Looper.getMainLooper())

    /** Whether the current call plays over the music link. */
    @Volatile private var overMusic = false

    override fun start(context: Context) {
        val manager = DiscordAudioManager::class.java
        // Opens the call link.
        patcher.patch(
            manager.getDeclaredMethod("j"),
            PreHook { param ->
                val audio = param.thisObject as DiscordAudioManager
                if (!audio.D || audio.e.isBluetoothScoOn) return@PreHook
                if (isConnected(audio, BluetoothProfile.A2DP)) {
                    playOverMusic(audio)
                    param.result = null
                } else {
                    // Headphones that just connected are often ready for calls first, and for music a moment later.
                    main.postDelayed({ if (started) leaveCallLink(audio) }, MUSIC_LINK_MS)
                }
            },
        )
        // Switches to an output.
        patcher.patch(
            manager.getDeclaredMethod("b", DeviceTypes::class.java),
            PreHook { param ->
                val audio = param.thisObject as DiscordAudioManager
                val device = param.args[0]
                if (!overMusic || device == DeviceTypes.BLUETOOTH_HEADSET) return@PreHook
                overMusic = false
                // INVALID is the end of the call, where Discord leaves call mode itself.
                if (audio.D && device != DeviceTypes.INVALID) audio.e.mode = AudioManager.MODE_IN_COMMUNICATION
            },
        )
        // Looks for Bluetooth headphones.
        patcher.patch(manager.getDeclaredMethod("g"), Hook { param -> keepListed(param.thisObject as DiscordAudioManager) })
    }

    override fun stop(context: Context) {
        main.removeCallbacksAndMessages(null)
    }

    /** Changes a call that's going on right away. */
    override fun onToggled() {
        val audio = DiscordAudioManager.d()
        if (started) {
            leaveCallLink(audio)
        } else if (overMusic) {
            overMusic = false
            if (!isOnBluetooth(audio)) return
            audio.e.mode = AudioManager.MODE_IN_COMMUNICATION
            audio.j()
        }
    }

    private fun isOnBluetooth(audio: DiscordAudioManager) = audio.D && audio.t == DeviceTypes.BLUETOOTH_HEADSET

    private fun leaveCallLink(audio: DiscordAudioManager) {
        if (overMusic || !isOnBluetooth(audio) || !isConnected(audio, BluetoothProfile.A2DP)) return
        audio.k() // closes the call link
        playOverMusic(audio)
    }

    private fun playOverMusic(audio: DiscordAudioManager) {
        if (!overMusic) logger.info("playing the call over the headphones' music link")
        overMusic = true
        audio.e.mode = AudioManager.MODE_NORMAL
    }

    /**
     * While a call plays on Bluetooth, Discord only takes headphones for connected when their call link is open or
     * Android names them as the active ones, and it can't always ask for those. Then it would move the call elsewhere.
     */
    private fun keepListed(audio: DiscordAudioManager) {
        if (!overMusic || !isOnBluetooth(audio)) return
        val place = DeviceTypes.BLUETOOTH_HEADSET.value
        if (isAvailable(audio.r[place]) || !isConnected(audio, BluetoothProfile.HEADSET)) return
        val headphones = audio.n?.connectedDevices?.firstOrNull() ?: return
        val devices = ArrayList(audio.r)
        devices[place] = AudioDevice(DeviceTypes.BLUETOOTH_HEADSET, true, headphones.address, headphones.name)
        synchronized(audio.i) { audio.r = devices }
        audio.s.k.onNext(devices)
    }

    private fun isAvailable(device: AudioDevice) = device.b

    private fun isConnected(audio: DiscordAudioManager, profile: Int): Boolean = try {
        audio.f.adapter?.getProfileConnectionState(profile) == BluetoothProfile.STATE_CONNECTED
    } catch (_: SecurityException) {
        false
    }

    private companion object {
        const val MUSIC_LINK_MS = 4000L
    }
}
