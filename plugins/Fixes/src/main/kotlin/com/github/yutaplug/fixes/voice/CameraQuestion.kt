package com.github.yutaplug.fixes.voice

import androidx.fragment.app.FragmentActivity
import com.aliucord.api.SettingsAPI
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.PreHook
import com.discord.widgets.voice.fullscreen.WidgetCallFullscreenViewModel
import com.discord.widgets.voice.fullscreen.WidgetCallPreviewFullscreenViewModel
import com.discord.widgets.voice.model.CameraState
import com.discord.widgets.voice.sheet.WidgetVoiceBottomSheet
import com.discord.widgets.voice.sheet.WidgetVoiceBottomSheetViewModel
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher
import com.github.yutaplug.fixes.OpenActivities
import de.robv.android.xposed.XC_MethodHook.MethodHookParam

/**
 * With [ASK] on, asks before the camera turns on in a call. The hooks are on what the camera buttons run: the call
 * screen's, the voice sheet's, and the two that join a voice channel with video. Turning the camera off isn't asked
 * about, and neither is starting or answering a video call in DMs, which says what it does.
 */
internal class CameraQuestion(private val patcher: FixPatcher, private val settings: SettingsAPI) {
    /** Set while a confirmed button runs again. Only used on the main thread. */
    private var confirmed = false

    fun start() {
        patcher.patch(
            WidgetCallFullscreenViewModel::class.java.getDeclaredMethod("toggleCameraPressed"),
            PreHook { call ->
                val model = call.thisObject as WidgetCallFullscreenViewModel
                ask(call, { isOff(model) }) { model.toggleCameraPressed() }
            },
        )
        patcher.patch(
            WidgetVoiceBottomSheetViewModel::class.java.getDeclaredMethod("onCameraButtonPressed"),
            PreHook { call ->
                val model = call.thisObject as WidgetVoiceBottomSheetViewModel
                ask(call, { isOff(model) }) { model.onCameraButtonPressed() }
            },
        )
        val withVideo = Boolean::class.javaPrimitiveType
        patcher.patch(
            WidgetVoiceBottomSheetViewModel::class.java.getDeclaredMethod("tryConnectToVoice", withVideo),
            PreHook { call ->
                val model = call.thisObject as WidgetVoiceBottomSheetViewModel
                ask(call, { call.args[0] == true }) { model.tryConnectToVoice(true) }
            },
        )
        patcher.patch(
            WidgetCallPreviewFullscreenViewModel::class.java.getDeclaredMethod("tryConnectToVoice", withVideo),
            PreHook { call ->
                val model = call.thisObject as WidgetCallPreviewFullscreenViewModel
                ask(call, { call.args[0] == true }) { model.tryConnectToVoice(true) }
            },
        )
    }

    private fun isOff(model: WidgetCallFullscreenViewModel): Boolean {
        val state = model.viewState as? WidgetCallFullscreenViewModel.ViewState.Valid
        return state?.cameraState == CameraState.CAMERA_OFF
    }

    private fun isOff(model: WidgetVoiceBottomSheetViewModel): Boolean {
        val controls = model.viewState?.bottomContent as? WidgetVoiceBottomSheet.BottomContent.Controls
        return controls?.cameraState == CameraState.CAMERA_OFF
    }

    /** Holds [call] back if it [turnsOn] the camera, and does it with [again] once confirmed. */
    private fun ask(call: MethodHookParam, turnsOn: () -> Boolean, again: () -> Unit) {
        if (confirmed || !settings.getBool(ASK.key, ASK.default) || !turnsOn()) return
        val screen = OpenActivities.front() as? FragmentActivity ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle("Turn on your camera?")
            .setDescription("Everyone in the call will be able to see you.")
            .setOnOkListener {
                dialog.dismiss()
                // The camera may have come on while the question was open: the same button would turn it off.
                if (turnsOn()) {
                    confirmed = true
                    try {
                        again()
                    } finally {
                        confirmed = false
                    }
                }
            }
        dialog.show(screen.supportFragmentManager, "FixesCameraConfirm")
        call.result = null
    }

    companion object {
        val ASK = FixOption(
            "askBeforeCamera",
            "Ask before turning on the camera",
            "Asks you to confirm before your camera turns on in a call, and before joining a voice channel with " +
                "video, so a wrong tap doesn't show you to everyone.",
            false,
        )
    }
}
