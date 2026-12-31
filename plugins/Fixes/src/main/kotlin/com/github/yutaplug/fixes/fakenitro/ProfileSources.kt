package com.github.yutaplug.fixes.fakenitro

/** What of a profile can come from somewhere else than Discord, and from where. */
internal enum class ProfilePart(val title: String, val source: String) {
    AVATAR("Avatar", "UserPFP"),
    BANNER("Banner", "USRBG"),
    DECORATION("Decoration", "Decor"),
    COLORS("Colors", "About Me"),
}

/**
 * Which parts of the open profiles were switched to the other version than the one that's normally shown, with the
 * labels of [SourceLabelsFix]. Only profiles ask, and it's forgotten when they close. Main thread only.
 */
internal object ProfileSources {
    private val switched = HashSet<Pair<Long, ProfilePart>>()

    /** Told about someone whose looks just arrived. Null while there are no labels. */
    private var listener: ((Long) -> Unit)? = null

    val hasLabels get() = listener != null

    fun start(onArrived: (Long) -> Unit) {
        listener = onArrived
    }

    fun stop() {
        listener = null
        switched.clear()
    }

    fun arrived(userId: Long) {
        listener?.invoke(userId)
    }

    fun isSwitched(part: ProfilePart, userId: Long) = switched.isNotEmpty() && switched.contains(userId to part)

    fun switch(part: ProfilePart, userId: Long) {
        val key = userId to part
        if (!switched.remove(key)) switched.add(key)
    }

    /** [userId]'s profile closed. */
    fun forget(userId: Long) {
        for (part in ProfilePart.values()) switched.remove(userId to part)
    }

    /** Whether the [other] version is shown, for a part where Discord's [own] normally comes first. */
    fun showsOther(part: ProfilePart, userId: Long, own: Any?, other: Any?): Boolean =
        other != null && (own != null) == isSwitched(part, userId)

    /** The version to show, for a part where Discord's [own] normally comes first. */
    fun <T : Any> pick(part: ProfilePart, userId: Long, own: T?, other: T?): T? =
        if (showsOther(part, userId, own, other)) other else own
}
