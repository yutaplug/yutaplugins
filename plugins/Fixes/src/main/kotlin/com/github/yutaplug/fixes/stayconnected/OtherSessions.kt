package com.github.yutaplug.fixes.stayconnected

import com.aliucord.utils.RxUtils.subscribe
import com.discord.api.presence.ClientStatus
import com.discord.models.domain.ModelSession
import com.discord.stores.StoreStream
import rx.Subscription

/**
 * Follows the status your account has on other devices, like a computer. Discord lists all of an account's connections
 * at each new one and whenever one of them changes.
 */
internal class OtherSessions(private val onChange: () -> Unit) {
    /** The most visible status of the others, or null when you're on none or invisible there. */
    @Volatile var status: ClientStatus? = null
        private set

    @Volatile private var ownId: String? = null

    private val subscriptions = ArrayList<Subscription>()

    fun start() {
        val gateway = StoreStream.getGatewaySocket()
        subscriptions += gateway.ready.subscribe {
            ownId = this.sessionId
            take(this.sessions)
        }
        subscriptions += gateway.sessionsReplace.subscribe { take(this) }
    }

    fun stop() {
        for (subscription in subscriptions) subscription.unsubscribe()
        subscriptions.clear()
        status = null
        ownId = null
    }

    private fun take(sessions: List<ModelSession>?) {
        val others = sessions.orEmpty().filter { counts(it) }.map { it.status }
        val now = when {
            "online" in others -> ClientStatus.ONLINE
            "dnd" in others -> ClientStatus.DND
            "idle" in others -> ClientStatus.IDLE
            else -> null
        }
        if (now == status) return
        status = now
        onChange()
    }

    /**
     * Phones don't count: two that both stay connected in the background would copy each other's status, and neither
     * would ever show as offline. "all" is what Discord makes of all connections, this one included.
     */
    private fun counts(session: ModelSession): Boolean {
        val id = session.sessionId
        return id != ALL && id != ownId && session.clientInfo?.client != "mobile"
    }

    private companion object {
        const val ALL = "all"
    }
}
