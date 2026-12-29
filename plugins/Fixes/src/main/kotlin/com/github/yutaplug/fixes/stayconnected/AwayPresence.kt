package com.github.yutaplug.fixes.stayconnected

import com.aliucord.Logger
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.github.yutaplug.fixes.FixPatcher
import rx.Subscription

/**
 * Tells Discord that you're away while the app is connected in the background: by docs.discord.food, `afk` decides
 * whether an account gets push notifications. 126.21 never sets it, since it isn't connected then.
 */
internal class AwayPresence(private val logger: Logger) {
    @Volatile private var away = false

    /** Whether the session was last told that you're away. A continued one still has it, so it isn't reset by a disconnect. */
    @Volatile private var toldAway = false

    private var watch: Subscription? = null

    fun start(patcher: FixPatcher) {
        // Discord's own updates, like a changed status, would take it back.
        val update = Class.forName("com.discord.gateway.GatewaySocket\$presenceUpdate\$1")
        val afk = update.getDeclaredField("\$afk").apply { isAccessible = true }
        patcher.patch(
            update.declaredMethods.first { it.name == "invoke" && it.returnType == Any::class.java },
            PreHook { call -> if (away && afk.get(call.thisObject) == null) afk.set(call.thisObject, true) },
        )
        // Also after each reconnect.
        watch = StoreStream.getGatewaySocket().connectionReady.subscribe { if (this == true) tell() }
    }

    fun stop() {
        watch?.unsubscribe()
        watch = null
        set(false)
    }

    fun set(isAway: Boolean) {
        away = isAway
        tell()
    }

    private fun tell() {
        if (!away && !toldAway) return
        ChannelSelector.getInstance().dispatcher.schedule {
            try {
                val now = away
                val own = StoreStream.getPresences().localPresence
                // False while there's no session: once there is, this runs again.
                if (own != null &&
                    StoreStream.getGatewaySocket().presenceUpdate(own.status, System.currentTimeMillis(), own.activities, now)
                ) {
                    toldAway = now
                }
            } catch (e: Throwable) {
                logger.error("Couldn't tell Discord whether you're away", e)
            }
        }
    }
}
