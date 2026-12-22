package com.github.yutaplug.fixes.statusline

import com.discord.api.activity.Activity
import com.discord.api.activity.ActivityType

/** Made-up activities, the way the API sends them, for the previews on the options pages. */
internal object SampleActivity {
    fun of(type: ActivityType): Activity = when (type) {
        ActivityType.STREAMING -> make("Twitch", type, "Building a castle")
        ActivityType.LISTENING -> make("Spotify", type, null)
        ActivityType.WATCHING -> make("YouTube", type, null)
        ActivityType.COMPETING -> make("Rocket League", type, null)
        else -> make("Minecraft", ActivityType.PLAYING, null)
    }

    private fun make(name: String, type: ActivityType, details: String?) = Activity(
        name, type, null, System.currentTimeMillis(), null, null, details, null, null, null, null, null, null, null, null,
        null, null, null,
    )
}
