package com.github.yutaplug.fixes.callsounds

/**
 * Newer Discord's sounds that 126.21 lacks, by the name of their file in Fixes' `res/raw` (from its web client). Those
 * with [asMedia] follow the media volume, like the activity itself; the others the ringer's, like Discord's call sounds.
 */
internal enum class CallSound(val file: String, val asMedia: Boolean = false) {
    CAMERA_ON("camera_on"),
    CAMERA_OFF("camera_off"),
    DISCONNECT("disconnect"),
    ACTIVITY_START("activity_launch", asMedia = true),
    ACTIVITY_END("activity_end", asMedia = true),
    ACTIVITY_JOIN("activity_user_join", asMedia = true),
    ACTIVITY_LEAVE("activity_user_left", asMedia = true),
}

/** Which sound a change in who's playing makes, by the rules of Discord's web client. */
internal object ActivityChange {
    /**
     * In the call you're in, from the people in each of its activities before and after: everyone in the call hears one
     * start, and only the people in it hear the rest.
     */
    fun inCall(before: Map<String, Set<Long>>, after: Map<String, Set<Long>>, me: Long): CallSound? {
        val mine = before.values.firstOrNull { it.contains(me) }
        val now = after.values.firstOrNull { it.contains(me) }
        return when {
            mine != null && now == null -> CallSound.ACTIVITY_END
            mine == null && now != null && now.size > 1 -> CallSound.ACTIVITY_JOIN
            mine != null && now != null && now.size != mine.size -> joinOrLeave(mine, now)
            after.size > before.size -> CallSound.ACTIVITY_START
            else -> null
        }
    }

    /** In a chat, where only your own activity makes sounds: who's in it before and after, null while you aren't. */
    fun inChat(before: Set<Long>?, after: Set<Long>?): CallSound? = when {
        before == null && after == null -> null
        before == null -> CallSound.ACTIVITY_START
        after == null -> CallSound.ACTIVITY_END
        before.size != after.size -> joinOrLeave(before, after)
        else -> null
    }

    private fun joinOrLeave(before: Set<Long>, after: Set<Long>) =
        if (after.size > before.size) CallSound.ACTIVITY_JOIN else CallSound.ACTIVITY_LEAVE
}
