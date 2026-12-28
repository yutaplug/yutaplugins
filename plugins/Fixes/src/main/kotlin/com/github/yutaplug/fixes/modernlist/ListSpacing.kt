package com.github.yutaplug.fixes.modernlist

/** The heights and gaps at the top of the channel list, in dp. */
internal enum class ListSpacing(
    /** Between the banner and what's under it. */
    val underBanner: Int,
    /** Between the server's name and members and the buttons. */
    val aboveButtons: Int,
    /** Above the lines that close the header and the boost bar. */
    val aboveLine: Int,
    /** Under every line. */
    val underLine: Int,
    val aboveBoostBar: Int,
    val boostBar: Int,
    /** Above and under the text of the Browse Channels and Events rows. Discord's own is 8. */
    val rowPadding: Int,
) {
    NORMAL(underBanner = 14, aboveButtons = 8, aboveLine = 12, underLine = 4, aboveBoostBar = 8, boostBar = 30, rowPadding = 8),
    COMPACT(underBanner = 10, aboveButtons = 6, aboveLine = 8, underLine = 2, aboveBoostBar = 6, boostBar = 24, rowPadding = 5),
}
