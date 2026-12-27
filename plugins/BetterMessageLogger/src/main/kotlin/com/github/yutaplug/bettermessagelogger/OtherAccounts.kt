package com.github.yutaplug.bettermessagelogger

import android.content.Context
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.api.SettingsAPI
import com.aliucord.utils.RxUtils.subscribe
import com.discord.gateway.GatewaySocket
import com.discord.stores.StoreGatewayConnection
import com.discord.stores.StoreStream
import f0.x
import org.json.JSONArray
import rx.Subscription
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import com.discord.api.message.Message as ApiMessage

/** An account the user logged in to on this phone. */
internal class SavedLogin(val id: Long, val name: String, val token: String) {
    companion object {
        /**
         * The accounts Fixes' Account switcher keeps in Discord's private storage. Only ever read: the logins are
         * never saved, logged or sent anywhere but to Discord.
         */
        fun all(): List<SavedLogin> = try {
            val saved = Utils.appContext.getSharedPreferences("FixesAccountSwitcher", Context.MODE_PRIVATE)
            val list = JSONArray(saved.getString("accounts", "[]"))
            val logins = ArrayList<SavedLogin>()
            var i = 0
            while (i < list.length()) {
                val account = list.optJSONObject(i++) ?: continue
                val id = account.optString("id").toLongOrNull() ?: continue
                val token = account.optString("token").takeIf { it.isNotEmpty() } ?: continue
                val name = if (account.isNull("global_name")) "" else account.optString("global_name")
                logins.add(SavedLogin(id, name.takeIf { it.trim().isNotEmpty() } ?: account.optString("username"), token))
            }
            logins
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * Logs deleted and edited messages of accounts that aren't open, each over an [AccountConnection] of its own. They're
 * connected only while Discord's own connection is, so nothing stays on in the background longer than the app does.
 * Without a chosen account, nothing here runs.
 */
internal class OtherAccounts(
    private val settings: SettingsAPI,
    private val log: MessageLog,
    private val logger: Logger,
) : AccountConnection.Listener {
    private val chosen = IdList("otherAccounts", "Other accounts", IdKind.USER)
    private val connections = HashMap<Long, AccountConnection>()
    private var following: Subscription? = null
    private var timer: ScheduledThreadPoolExecutor? = null
    private var client: x? = null

    @Volatile private var appConnected = false

    /** Told on the main thread when an account's status changes, while the settings are open. */
    @Volatile var statusChanged: (() -> Unit)? = null

    @Synchronized
    fun start() {
        if (following != null || chosen.read(settings).isEmpty()) return
        timer = ScheduledThreadPoolExecutor(1, ThreadPoolExecutor.DiscardPolicy()).apply { removeOnCancelPolicy = true }
        following = StoreStream.getGatewaySocket().connectionReady.subscribe { follow(this == true) }
    }

    @Synchronized
    fun stop() {
        following?.unsubscribe()
        following = null
        appConnected = false
        connections.values.forEach { it.end() }
        connections.clear()
        timer?.shutdownNow()
        timer = null
        client = null
        OtherPlaces.clear()
        log.forgetOtherAccounts()
    }

    /** The accounts that can be chosen: all saved ones but the open one, which is logged anyway. */
    fun choices(): List<SavedLogin> {
        val open = Filters.myId()
        return SavedLogin.all().filter { it.id != open }
    }

    fun isOn(id: Long) = chosen.contains(settings, id)

    fun set(id: Long, on: Boolean) {
        chosen.set(settings, id, on)
        if (chosen.read(settings).isEmpty()) return stop()
        synchronized(this) {
            // Also when it's turned on again after it failed: that's asking for another try.
            connections.remove(id)?.end()
            if (following == null) start() else timer?.execute(::update)
        }
    }

    fun status(id: Long): String {
        if (!isOn(id)) return "Off"
        return when (synchronized(this) { connections[id] }?.state) {
            AccountConnection.State.CONNECTED -> "On · connected"
            AccountConnection.State.CONNECTING -> "On · connecting…"
            AccountConnection.State.LOGGED_OUT -> "Logged out. Log in to it again, then turn this off and on"
            AccountConnection.State.REFUSED -> "Discord doesn't accept the connection. Turn this off and on to try again"
            AccountConnection.State.PAUSED, null -> "On · connects while Discord is open"
        }
    }

    /** Discord's own connection came or went. It goes when the app has been in the background for a while. */
    private fun follow(connected: Boolean) {
        appConnected = connected
        // Discord connects first, and a short drop of its connection doesn't have to cost the others theirs.
        synchronized(this) { timer }?.schedule(::update, if (connected) AFTER_APP_MS else DROP_MS, TimeUnit.MILLISECONDS)
    }

    private fun update() {
        try {
            synchronized(this) {
                val timer = timer ?: return
                if (!appConnected) return connections.values.forEach { it.pause() }
                val on = chosen.read(settings)
                val logins = choices().filter { it.id in on }
                // Also ends the connection of an account that was opened or removed since.
                connections.keys.filter { id -> logins.none { it.id == id } }.forEach { connections.remove(it)?.end() }
                for (login in logins) {
                    connections.getOrPut(login.id) { AccountConnection(login, ::client, timer, ::identity, this) }.open()
                }
            }
        } catch (error: Exception) {
            logger.error("Could not connect other accounts", error)
        }
        tellStatus()
    }

    /** Has a lock of its own: connections ask for it while they hold theirs, which this class takes after its own. */
    private fun client(): x = synchronized(connections) { client ?: x().also { client = it } }

    /**
     * How Discord's own connection describes this app and phone. The others have to say the same: Discord logs
     * accounts out when their login is suddenly used by what looks like another app.
     */
    private fun identity(): Map<*, *>? = try {
        val socket = StoreGatewayConnection::class.java.getDeclaredField("socket").apply { isAccessible = true }
            .get(StoreStream.getGatewaySocket())
        val properties = GatewaySocket::class.java.getDeclaredField("identifyProperties").apply { isAccessible = true }
        (properties.get(socket) as Map<*, *>).takeIf { it.isNotEmpty() }
    } catch (error: Exception) {
        logger.error("Could not read Discord's connection properties", error)
        null
    }

    private fun tellStatus() {
        if (statusChanged != null) Utils.mainThread.post { statusChanged?.invoke() }
    }

    // region Events, on the connections' own threads

    override fun onCreated(accountId: Long, message: ApiMessage) = guard("read a new message") {
        log.onCreatedElsewhere(accountId, message)
    }

    override fun onUpdated(accountId: Long, message: ApiMessage) = guard("log an edit") {
        log.onUpdateElsewhere(accountId, message)
    }

    override fun onDeleted(channelId: Long, ids: List<Long>) = guard("log a deletion") {
        log.onDeleteElsewhere(channelId, ids)
    }

    override fun onState(accountId: Long, state: AccountConnection.State) {
        logger.info("Other account: $state")
        tellStatus()
    }

    override fun onProblem(problem: String) = logger.warn("Other account: $problem")

    private inline fun guard(action: String, work: () -> Unit) {
        try {
            work()
        } catch (error: Exception) {
            logger.error("Could not $action of another account", error)
        }
    }

    // endregion

    private companion object {
        const val AFTER_APP_MS = 5_000L
        const val DROP_MS = 15_000L
    }
}
