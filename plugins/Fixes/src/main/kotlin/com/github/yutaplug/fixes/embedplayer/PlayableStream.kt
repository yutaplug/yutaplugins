package com.github.yutaplug.fixes.embedplayer

/** Why something can't be played, in words for the user. */
internal class CantPlay(message: String) : Exception(message)

/**
 * One quality of a video. [side] is its shorter side (what "1080p" counts, also for portrait videos). [url] is its
 * file, with [silent] when its sound is separate ([PlayableStream.audio]), or null when the stream picks it by size.
 */
internal class Version(val label: String, val side: Int, val width: Int, val height: Int, val url: String?, val silent: Boolean)

/** Subtitles in one language. */
internal class CaptionTrack(val label: String, val url: String)

/** One of the songs of an album, playlist or set. [load] finds its stream when its turn comes. */
internal class Song(val title: String, val load: () -> PlayableStream)

/**
 * What a site gave for a link: either [hls], one address with every quality in it, or files ([versions], best first).
 * [headers] are sent with every request for them.
 */
internal class PlayableStream(
    val title: String?,
    val hls: String? = null,
    val versions: List<Version> = emptyList(),
    val audio: String? = null,
    val captions: List<CaptionTrack> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val live: Boolean = false,
    /** Only part of the song. */
    val preview: Boolean = false,
    /** Read in pieces: YouTube slows down a file that's asked for whole. */
    val inPieces: Boolean = false,
) {
    /**
     * The version for [side], or the next one down (the smallest when all are bigger). Null for [AUTO] on a stream
     * that chooses for itself.
     */
    fun versionFor(side: Int, screenSide: Int): Version? {
        if (side == AUTO && hls != null) return null
        val wanted = if (side == AUTO) screenSide else side
        return versions.firstOrNull { it.side <= wanted } ?: versions.lastOrNull()
    }

    /** What can be saved as one file: everything but streams that only come in pieces. */
    fun downloads(canJoin: Boolean): List<Version> = versions.filter { it.url != null && (!it.silent || (canJoin && audio != null)) }

    companion object {
        const val AUTO = 0
    }
}

/** What a link plays: one stream, or an album's or playlist's songs. */
internal class Resolved(val stream: PlayableStream?, val songs: List<Song> = emptyList())
