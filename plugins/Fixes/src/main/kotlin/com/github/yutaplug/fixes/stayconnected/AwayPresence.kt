package com.github.yutaplug.fixes.stayconnected

import com.aliucord.Logger
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.presence.ClientStatus
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.github.yutaplug.fixes.FixPatcher
import rx.Subscription

/**
 * Tells Discord that you're away while the app is connected in the background: by docs.discord.food, `afk` decides
 * whether an account gets push notifications. 126.21 never sets it, since it isn't connected then.
 *
 * While [looksOffline], this connection's status is also invisible. Only the connection's: the account's own status,
 * which all your devices share, stays as you picked it. docs.discord.food doesn't say what others see when one
 * connection is invisible and another isn't, so with a computer connected, this one has the computer's status.
 */
internal class AwayPresence(private val logger: Logger, private val looksOffline: () -> Boolean) {
    @Volatile private var away = false

    /** Whether the session was last told that you're away. A continued one still has it, so it isn't reset by a disconnect. */
    @Volatile private var toldAway = false

    /** The status it was last told. */
    @Volatile private var toldStatus: ClientStatus? = null

    /** In a call you're not away, also with another app open. */
    @Volatile private var inCall = false

    private val others = OtherSessions { refresh() }
    private val subscriptions = ArrayList<Subscription>()

    fun start(patcher: FixPatcher) {
        // Discord's own updates, like a changed status, would take it back.
        val update = Class.forName("com.discord.gateway.GatewaySocket\$presenceUpdate\$1")
        val afk = update.getDeclaredField("\$afk").apply { isAccessible = true }
        val status = update.getDeclaredField("\$status").apply { isAccessible = true }
        patcher.patch(
            update.declaredMethods.first { it.name == "invoke" && it.returnType == Any::class.java },
            PreHook { call ->
                val normal = status.get(call.thisObject) as? ClientStatus
                val shown = shownFor(normal)
                if (shown != normal) status.set(call.thisObject, shown)
                toldStatus = shown
                if (away && afk.get(call.thisObject) == null) afk.set(call.thisObject, true)
            },
        )
        others.start()
        subscriptions += StoreStream.getVoiceChannelSelected().observeSelectedVoiceChannelId().subscribe {
            val now = this > 0
            if (now != inCall) {
                inCall = now
                refresh()
            }
        }
        // Also after each reconnect.
        subscriptions += StoreStream.getGatewaySocket().connectionReady.subscribe { if (this == true) tell() }
    }

    fun stop() {
        for (subscription in subscriptions) subscription.unsubscribe()
        subscriptions.clear()
        others.stop()
        set(false)
    }

    fun set(isAway: Boolean) {
        away = isAway
        tell()
    }

    private fun shownFor(normal: ClientStatus?): ClientStatus? =
        if (!away || inCall || !looksOffline()) normal else others.status ?: ClientStatus.INVISIBLE

    /** After something it goes by changed. Discord answers each update with the list of connections, so only when needed. */
    private fun refresh() {
        if (away) tell(onlyIfChanged = true)
    }

    private fun tell(onlyIfChanged: Boolean = false) {
        if (!away && !toldAway) return
        ChannelSelector.getInstance().dispatcher.schedule {
            try {
                val now = away
                val own = StoreStream.getPresences().localPresence
                if (own == null || onlyIfChanged && shownFor(own.status) == toldStatus) return@schedule
                // False while there's no session: once there is, this runs again.
                if (StoreStream.getGatewaySocket().presenceUpdate(own.status, System.currentTimeMillis(), own.activities, now)) {
                    toldAway = now
                }
            } catch (e: Throwable) {
                logger.error("Couldn't tell Discord whether you're away", e)
            }
        }
    }
}
