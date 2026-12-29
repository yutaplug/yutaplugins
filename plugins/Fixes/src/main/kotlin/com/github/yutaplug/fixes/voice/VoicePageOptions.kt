package com.github.yutaplug.fixes.voice

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.fragments.SelectDialog
import com.aliucord.patcher.Hook
import com.discord.views.CheckedSetting
import com.discord.widgets.settings.WidgetSettingsVoice
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.FixPatcher

/**
 * Part of [VoiceFix]: its options in Discord's own Voice & Video settings too, at the end of the Video section, and the
 * microphone under Input Mode. They're the ones on the fix's options page. [changed] runs after a switch was saved,
 * [chosen] after something was picked from a list.
 */
internal class VoicePageOptions(
    private val patcher: FixPatcher,
    private val settings: SettingsAPI,
    private val changed: (FixOption) -> Unit,
    private val chosen: (FixChoice) -> Unit,
) {
    fun start() {
        patcher.patch(
            WidgetSettingsVoice::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val page = call.args[0] as View
                val video = page.findViewById<ViewGroup>(Utils.getResId("settings_voice_video_container", "id"))
                if (video != null) fill(call.thisObject as WidgetSettingsVoice, video)
                if (Microphone.CAN_CHOOSE) addMicrophone(call.thisObject as WidgetSettingsVoice, page)
            },
        )
    }

    private fun addMicrophone(page: WidgetSettingsVoice, root: View) {
        val mode = root.findViewById<View>(Utils.getResId("settings_voice_mode", "id")) ?: return
        val list = mode.parent as? ViewGroup ?: return
        list.addView(choice(page, list, Microphone.CHOICE), list.indexOfChild(mode) + 1)
    }

    private fun fill(page: WidgetSettingsVoice, video: ViewGroup) {
        video.addView(switch(video, CameraQuestion.ASK))
        video.addView(switch(video, MuteSync.SYNC))
        video.addView(switch(video, ScreenShareQuality.ASK))
        video.addView(switch(video, ScreenShareQuality.ADVANCED))
        video.addView(choice(page, video, ScreenShareQuality.RESOLUTION))
        video.addView(choice(page, video, ScreenShareQuality.FRAME_RATE))
        if (ScreenShareQuality.CAN_SHARE_AUDIO) video.addView(switch(video, ScreenShareQuality.AUDIO))
        video.addView(switch(video, CallSwipe.OPEN))
        video.addView(switch(video, SwipeDownToClose.CLOSE))
        video.addView(switch(video, FloatingCamera.SHOW))
        video.addView(switch(video, FloatingCamera.OVER_APPS))
    }

    private fun switch(video: ViewGroup, option: FixOption): View {
        val type = CheckedSetting.ViewType.SWITCH
        val row = Utils.createCheckedSetting(video.context, type, option.title, option.description)
        row.isChecked = settings.getBool(option.key, option.default)
        row.setOnCheckedListener { on ->
            settings.setBool(option.key, on)
            changed(option)
        }
        return row
    }

    /** A copy of the page's Input Mode row: the title, what's picked under it, and an arrow. */
    private fun choice(page: WidgetSettingsVoice, list: ViewGroup, choice: FixChoice): View {
        val spare = LayoutInflater.from(list.context)
            .inflate(Utils.getResId("widget_settings_voice", "layout"), list, false)
        val row = spare.findViewById<ViewGroup>(Utils.getResId("settings_voice_mode", "id"))
        (row.parent as ViewGroup).removeView(row)
        row.id = View.NO_ID
        row.findViewById<TextView>(Utils.getResId("settings_voice_mode_header", "id")).text = choice.title
        val picked = row.findViewById<TextView>(Utils.getResId("settings_voice_mode_value", "id"))
        picked.text = choice.labelOf(settings.getString(choice.key, choice.default))
        row.setOnClickListener {
            SelectDialog().apply {
                title = choice.title
                items = choice.choices.map { it.first }.toTypedArray()
                onResultListener = { which ->
                    val (label, value) = choice.choices[which]
                    settings.setString(choice.key, value)
                    picked.text = label
                    chosen(choice)
                }
            }.show(page.parentFragmentManager, "FixesVoiceChoice")
        }
        return row
    }
}
