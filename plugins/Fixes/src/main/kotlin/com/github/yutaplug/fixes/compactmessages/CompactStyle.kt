package com.github.yutaplug.fixes.compactmessages

/** What compact rows show, from the fix's options. The same for every row until the fix starts again. */
internal class CompactStyle(
    val avatars: Boolean,
    /** Pictures (and a system message's icon) go between the time and the name, where there's room ([CompactTime.leavesRoom]). */
    val avatarsLeft: Boolean,
    val roleIcons: Boolean,
    val serverTags: Boolean,
    /** The text always starts under the name, never beside it. */
    val textBelow: Boolean,
)
