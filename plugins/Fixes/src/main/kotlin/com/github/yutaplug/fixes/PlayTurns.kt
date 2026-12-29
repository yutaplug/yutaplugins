package com.github.yutaplug.fixes

/** The fixes' own players take turns: when one starts, the others pause. Main thread only. */
internal object PlayTurns {
    private val players = HashMap<Any, () -> Unit>()

    /** [pause] is called when another player starts, until [leave]. */
    fun join(player: Any, pause: () -> Unit) {
        players[player] = pause
    }

    fun leave(player: Any) {
        players.remove(player)
    }

    fun start(player: Any) {
        for ((other, pause) in ArrayList(players.entries)) if (other !== player) pause()
    }
}
