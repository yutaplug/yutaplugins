package com.github.yutaplug.fixes.mediagroups

import android.content.Context

/** Something [MediaViewer] can open, and swipe to from the one before or after it. */
internal interface Viewable {
    val isVideo: Boolean

    /** Whether it's a spoiler nobody looked at yet. */
    val isCovered: Boolean

    /** Called when it's opened, which shows a spoiler, as tapping it in the chat would. */
    fun uncover()

    /** Links to a picture of it for a box of [size] pixels, the best one first. */
    fun thumbs(size: Int): List<String>

    /** Starts Discord's media screen for it. */
    fun open(context: Context)
}
