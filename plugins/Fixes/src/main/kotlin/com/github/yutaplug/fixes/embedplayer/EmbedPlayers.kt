package com.github.yutaplug.fixes.embedplayer

/**
 * The embeds being played, each with a [StreamPlayer] of its own, in the order they were started: one, or up to
 * [MOST] with [several]. Main thread only.
 */
internal class EmbedPlayers(private val several: () -> Boolean, private val make: () -> StreamPlayer) {
    private val players = ArrayList<StreamPlayer>()

    val all: List<StreamPlayer> get() = players

    /** What plays the embed [key], if it's being played. */
    fun of(key: String): StreamPlayer? = players.firstOrNull { it.playback?.key == key }

    fun start(next: Playback): StreamPlayer {
        if (several()) {
            of(next.key)?.let { end(it) }
            // Each keeps memory and one of the phone's few video decoders: one that's paused goes first.
            while (players.size >= MOST) end(players.firstOrNull { !it.wantsToPlay && !it.isWaiting } ?: players[0])
        } else {
            stopAll()
        }
        val player = make()
        players.add(player)
        player.start(next)
        return player
    }

    /** [player] has stopped. */
    fun remove(player: StreamPlayer) {
        players.remove(player)
    }

    fun pauseAll() {
        for (player in ArrayList(players)) player.pause()
    }

    fun stopAll() {
        for (player in ArrayList(players)) end(player)
    }

    private fun end(player: StreamPlayer) {
        players.remove(player)
        player.stop()
    }

    private companion object {
        const val MOST = 4
    }
}
