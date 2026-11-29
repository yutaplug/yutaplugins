package com.github.yutaplug.fixes.settings

import android.content.Context
import com.github.yutaplug.fixes.Fix

/** Settings Discord 126.21 still syncs through its old settings API, which no longer has them. */
internal class SavedSettings :
    Fix(
        "SettingsFix",
        "Settings",
        "Fixes who can send you friend requests (Privacy & Safety) and the options in Text & Images and " +
            "Accessibility, like playing GIFs and animated emojis, not saving or going back after a restart.",
    ) {
    private var media: MediaChoices? = null
    private var friendRequests: FriendRequestPrivacy? = null

    override fun start(context: Context) {
        friendRequests = FriendRequestPrivacy(patcher, logger).also { it.start() }
        media = MediaChoices(patcher, logger).also { it.start(context) }
    }

    override fun stop(context: Context) {
        friendRequests?.stop()
        friendRequests = null
        media = null
    }
}
