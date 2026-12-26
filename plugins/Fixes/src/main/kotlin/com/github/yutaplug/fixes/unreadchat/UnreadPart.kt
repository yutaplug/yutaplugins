package com.github.yutaplug.fixes.unreadchat

import com.aliucord.Logger
import com.aliucord.api.PatcherAPI
import com.github.yutaplug.fixes.FixPatcher

/** One part of [UnreadMessagesFix], with hooks of its own, so turning it on or off leaves the other parts running. */
internal abstract class UnreadPart(name: String, api: PatcherAPI) {
    val patcher = FixPatcher(api)
    val logger = Logger("Fixes/$name")
    private var running = false

    protected abstract fun start()

    protected abstract fun stop()

    fun turn(on: Boolean) {
        if (on == running) return
        running = on
        try {
            if (on) start() else stop()
        } catch (e: Throwable) {
            logger.error("Couldn't turn ${if (on) "on" else "off"}", e)
            if (on) {
                turn(false)
                return
            }
        }
        if (!on) patcher.unpatchAll()
    }
}
