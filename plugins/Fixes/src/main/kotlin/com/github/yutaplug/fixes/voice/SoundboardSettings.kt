package com.github.yutaplug.fixes.voice

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.discord.views.CheckedSetting
import com.discord.widgets.settings.WidgetSettingsVoice
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.FixPatcher

/**
 * Where the soundboard's settings live, like desktop: Voice settings has a Soundboard section (mute every sound, and
 * the soundboard's volume), and a person's profile sheet in a call has "Mute Soundboard" for that person's sounds,
 * under Discord's own per-person Mute and Deafen. They used to be rows in the call controls' expanded list.
 */
internal class SoundboardSettings(
    private val patcher: FixPatcher,
    private val settings: SettingsAPI,
    private val logger: Logger,
) {
    val mutedAll: Boolean get() = settings.getBool(MUTED_KEY, false)

    val volumePercent: Int get() = Math.max(0, Math.min(100, settings.getInt(VOLUME_KEY, 100)))

    /** Whether [userId]'s sounds are muted here. */
    fun mutes(userId: Long): Boolean = userId in mutedUsers()

    private fun mutedUsers(): Set<Long> =
        settings.getString(MUTED_USERS_KEY, "").split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

    private fun setMuted(userId: Long, muted: Boolean) {
        val users = mutedUsers().toMutableSet()
        if (muted) users.add(userId) else users.remove(userId)
        settings.setString(MUTED_USERS_KEY, users.joinToString(","))
    }

    fun start() {
        patcher.patch(
            WidgetSettingsVoice::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    addVoiceSettings(call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the soundboard to Voice settings", e)
                }
            },
        )
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                val state = call.args[0] as? WidgetUserSheetViewModel.ViewState.Loaded ?: return@Hook
                try {
                    configureUserSwitch((call.thisObject as WidgetUserSheet).view ?: return@Hook, state)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Mute Soundboard to the profile", e)
                }
            },
        )
    }

    // region Voice settings

    /** A "Soundboard" header after the Output volume, then a Mute Soundboard switch and a volume slider. */
    private fun addVoiceSettings(root: View) {
        val output = root.findViewById<View>(Utils.getResId("settings_voice_output_volume_wrap", "id")) ?: return
        val list = output.parent as? ViewGroup ?: return
        if (list.findViewWithTag<View>(SECTION_TAG) != null) return
        val context = root.context
        val copy = LayoutInflater.from(context).inflate(Utils.getResId("widget_settings_voice", "layout"), FrameLayout(context), false)
        val header = take<TextView>(copy, "settings_voice_output_header") ?: return
        val toggle = take<CheckedSetting>(copy, "settings_voice_overlay_toggle") ?: return
        val volume = take<ViewGroup>(copy, "settings_voice_output_volume_wrap") ?: return
        header.text = "Soundboard"
        header.tag = SECTION_TAG

        toggle.setText("Mute Soundboard")
        toggle.setSubtext("Don't play anyone's soundboard sounds in calls. They still show who's playing one.")
        toggle.isChecked = mutedAll
        toggle.setOnCheckedListener { checked -> settings.setBool(MUTED_KEY, checked) }

        // The copied Output volume block: its label says Volume; the slider goes from silent to full.
        val seek = volume.findViewById<SeekBar>(Utils.getResId("settings_voice_output_volume", "id"))
        seek?.id = View.generateViewId()
        seek?.max = 100
        seek?.progress = volumePercent
        seek?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) settings.setInt(VOLUME_KEY, progress)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {}

            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
        (volume.getChildAt(0) as? TextView)?.text = "Soundboard Volume"

        var at = list.indexOfChild(output) + 1
        for (view in listOf(header, toggle, volume)) list.addView(view, at++)
    }

    // endregion

    // region profile sheet

    /** "Mute Soundboard" after Discord's per-person Deafen switch, while their voice settings show. */
    private fun configureUserSwitch(root: View, state: WidgetUserSheetViewModel.ViewState.Loaded) {
        val voice = root.findViewById<ViewGroup>(Utils.getResId("user_sheet_profile_voice_settings_view", "id")) ?: return
        val deafen = voice.findViewById<View>(Utils.getResId("user_sheet_deafen", "id")) ?: return
        val list = deafen.parent as? ViewGroup ?: return
        val userId = state.user.id
        var switch = list.findViewWithTag<CompoundButton>(USER_TAG)
        if (switch == null) {
            val copy = LayoutInflater.from(root.context)
                .inflate(Utils.getResId("user_profile_voice_settings_view", "layout"), FrameLayout(root.context), false)
            switch = take<CompoundButton>(copy, "user_sheet_deafen") ?: return
            switch.tag = USER_TAG
            switch.text = "Mute Soundboard"
            list.addView(switch, list.indexOfChild(deafen) + 1)
        }
        val me = StoreStream.getUsers().me.id
        switch.visibility = if (state.showVoiceSettings && userId != me) View.VISIBLE else View.GONE
        switch.setOnCheckedChangeListener(null)
        switch.isChecked = mutes(userId)
        switch.setOnCheckedChangeListener { _, checked -> setMuted(userId, checked) }
    }

    // endregion

    /** The view [name] out of a fresh copy of a layout, with an id of its own. */
    private fun <T : View> take(copy: View, name: String): T? {
        val view = copy.findViewById<T>(Utils.getResId(name, "id")) ?: return null
        (view.parent as? ViewGroup)?.removeView(view)
        view.id = View.generateViewId()
        return view
    }

    companion object {
        const val MUTED_KEY = "soundboard.muted"
        const val VOLUME_KEY = "soundboard.volume"
        const val MUTED_USERS_KEY = "soundboard.mutedUsers"
        private const val SECTION_TAG = "FixesSoundboardSettings"
        private const val USER_TAG = "FixesSoundboardMuteUser"
    }
}
