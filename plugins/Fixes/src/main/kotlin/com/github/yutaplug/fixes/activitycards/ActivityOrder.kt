package com.github.yutaplug.fixes.activitycards

import com.discord.api.activity.Activity
import com.discord.api.activity.ActivityType

/** The order newer Discord shows someone's activities in, from its web app: a game comes before the music. */
internal object ActivityOrder {
    fun sorted(activities: List<Activity>): List<Activity> = activities.sortedWith(
        compareByDescending<Activity> { rank(it.p()) }.thenByDescending { isRich(it) }.thenByDescending { it.d() },
    )

    private fun rank(type: ActivityType?): Int = when (type) {
        ActivityType.CUSTOM_STATUS -> 4
        ActivityType.COMPETING -> 3
        ActivityType.STREAMING -> 2
        ActivityType.PLAYING -> 1
        else -> 0
    }

    /** Whether newer Discord counts an activity as having details: text, a picture's details, or a party. */
    fun isRich(activity: Activity): Boolean {
        val assets = activity.b()
        return activity.e() != null || activity.l() != null || activity.i() != null ||
            (assets != null && (assets.a() != null || assets.d() != null))
    }
}
