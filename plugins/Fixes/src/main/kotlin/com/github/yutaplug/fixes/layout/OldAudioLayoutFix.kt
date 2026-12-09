package com.github.yutaplug.fixes.layout

import android.content.Context
import com.aliucord.api.SettingsAPI
import com.github.yutaplug.fixes.Fix

/**
 * The audio player's older look (the file's card with a player bar under it), instead of newer Discord's round play
 * button. It was the Audio player fix's "Old layout" option; the audio player reads [active] when it draws a file.
 */
internal class OldAudioLayoutFix :
    Fix(
        "AudioPlayerOldLayout",
        "Old audio player layout",
        "Shows audio files as their file card with a bigger player bar under it (play button, position, seek bar and " +
            "length), instead of newer Discord's compact player. Needs the Audio player option on.",
    ) {
    override fun start(context: Context) {
        active = true
    }

    override fun stop(context: Context) {
        active = false
    }

    companion object {
        @Volatile var active = false
            private set

        /** The Audio player's old option, saved under this key, turns this on once for those who had it on. */
        private const val OLD_OPTION = "audioPlayerOldLayout"

        fun carryOverOption(settings: SettingsAPI) {
            if (!settings.exists(OLD_OPTION)) return
            if (settings.getBool(OLD_OPTION, false) && !settings.exists("enabled_AudioPlayerOldLayout")) {
                settings.setBool("enabled_AudioPlayerOldLayout", true)
            }
            settings.remove(OLD_OPTION)
        }
    }
}
