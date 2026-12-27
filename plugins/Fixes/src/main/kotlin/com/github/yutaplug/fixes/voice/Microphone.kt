package com.github.yutaplug.fixes.voice

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.PreHook
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixPatcher
import org.webrtc.voiceengine.WebRtcAudioManager
import org.webrtc.voiceengine.WebRtcAudioRecord

/**
 * The microphone calls record with. Android picks one that belongs to what the call plays on; [CHOICE] asks it for
 * another ([AudioRecord.setPreferredDevice], Android 6 and newer), also during a call. While that one isn't connected,
 * Android picks again. The devices' ids change each time they're connected, so the kind of microphone is saved.
 *
 * Bluetooth isn't a choice: its microphone only works while the headphones' call link is open, which is when the call
 * plays on them, and Android uses it by itself then.
 *
 * Like [VoiceChanger], this needs the engine to record in Java (`WebRtcAudioRecord`) and not through OpenSL ES, which
 * is decided when the engine starts.
 */
internal object Microphone {
    private const val AUTOMATIC = "AUTO"
    private const val PHONE = "PHONE"
    private const val WIRED = "WIRED"
    private const val USB = "USB"

    /** Android 6 added asking for a device. */
    val CAN_CHOOSE = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M

    val CHOICE = FixChoice(
        "callMicrophone",
        "Microphone in calls",
        "Automatic uses the one that belongs to what the call plays on, like your Bluetooth headphones' own. Another " +
            "one is used while it's connected, also if you pick it during a call. To use your phone's with Bluetooth " +
            "headphones without the sound of a phone call, turn on Bluetooth call quality in Other.",
        listOf("Automatic" to AUTOMATIC, "Phone" to PHONE, "Wired headset" to WIRED, "USB" to USB),
        AUTOMATIC,
    )

    private val main = Handler(Looper.getMainLooper())
    private val audio by lazy { Utils.appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    @Volatile private var picked = AUTOMATIC

    /** The call's recorder while it records, and what follows devices being connected then. Both guarded by this. */
    private var recorder: AudioRecord? = null
    private var devices: AudioDeviceCallback? = null

    /** Whether the engine started with OpenSL ES allowed, so a choice may only work after a restart. */
    private var startedWithoutJava = false

    /** Whether the engine has to record in Java for the choice to work. */
    val needsJava get() = picked != AUTOMATIC

    fun load(settings: SettingsAPI) {
        picked = if (CAN_CHOOSE) settings.getString(CHOICE.key, CHOICE.default) else AUTOMATIC
    }

    fun start(patcher: FixPatcher, logger: Logger) {
        if (!CAN_CHOOSE) return
        val engine = WebRtcAudioRecord::class.java
        val recordField = engine.getDeclaredField("audioRecord").apply { isAccessible = true }
        // Once each time the engine starts or stops recording, on its own thread.
        patcher.patch(
            engine.getDeclaredMethod("startRecording"),
            PreHook { call ->
                try {
                    (recordField.get(call.thisObject) as? AudioRecord)?.let { follow(it) }
                } catch (e: Throwable) {
                    logger.error("Couldn't choose the call's microphone", e)
                }
            },
        )
        patcher.patch(engine.getDeclaredMethod("stopRecording"), PreHook { leave() })
    }

    /** Gives the microphone of a call that's going on back to Android. */
    fun stop() {
        picked = AUTOMATIC
        apply()
        leave()
    }

    /** Applies a new choice, also to a call that's going on. */
    fun changed(settings: SettingsAPI) {
        load(settings)
        apply()
        if (!needsJava) return
        if (engineAllowsOpenSl()) startedWithoutJava = true
        VoiceChanger.keepMicOnJava()
        if (startedWithoutJava) Utils.showToast("If the microphone doesn't change, restart Discord once.")
    }

    /** Asks Android to record [record] with the chosen microphone, or to pick one itself. */
    fun choose(record: AudioRecord) {
        if (!CAN_CHOOSE) return
        val wanted = find()
        if (record.preferredDevice?.id != wanted?.id) record.preferredDevice = wanted
    }

    /** For /davevoice: what's chosen, and what Android really records with. */
    fun status(): String {
        val used = synchronized(this) {
            val record = recorder
            when {
                !CAN_CHOOSE -> "chosen by Android"
                record == null -> "not recording"
                else -> "recording with ${record.routedDevice?.let { nameOf(it.type) } ?: "an unknown one"}"
            }
        }
        return "Microphone: ${CHOICE.labelOf(picked)}, $used"
    }

    @Synchronized
    private fun follow(record: AudioRecord) {
        recorder = record
        choose(record)
        if (devices != null) return
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = apply()

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = apply()
        }
        audio.registerAudioDeviceCallback(callback, main)
        devices = callback
    }

    @Synchronized
    private fun leave() {
        recorder = null
        devices?.let { audio.unregisterAudioDeviceCallback(it) }
        devices = null
    }

    @Synchronized
    private fun apply() {
        recorder?.let { choose(it) }
    }

    private fun find(): AudioDeviceInfo? {
        val types = when (picked) {
            PHONE -> intArrayOf(AudioDeviceInfo.TYPE_BUILTIN_MIC)
            WIRED -> intArrayOf(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            USB -> intArrayOf(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY)
            else -> return null
        }
        val found = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { types.contains(it.type) }
        // Phones list the one for calls and the one by the camera, which Android's own setup calls "back".
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) found.firstOrNull { it.address != "back" }?.let { return it }
        return found.firstOrNull()
    }

    private fun nameOf(type: Int) = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "the phone's"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "a wired headset's"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "a Bluetooth one"
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "a USB one"
        else -> "one of type $type"
    }

    /** Discord says whether OpenSL ES may be used right before its engine starts, and at no other time. */
    private fun engineAllowsOpenSl(): Boolean = try {
        val manager = WebRtcAudioManager::class.java
        fun flag(name: String) = manager.getDeclaredField(name).apply { isAccessible = true }.getBoolean(null)
        flag("blacklistDeviceForOpenSLESUsageIsOverridden") && !flag("blacklistDeviceForOpenSLESUsage")
    } catch (_: Throwable) {
        false
    }
}
