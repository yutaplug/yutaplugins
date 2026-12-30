package com.github.yutaplug.fixes.stayconnected

import android.content.Context
import android.os.Build
import com.aliucord.Utils
import com.aliucord.patcher.PreHook
import com.aliucord.utils.RxUtils.subscribe
import com.discord.gateway.GatewaySocket
import com.discord.stores.StoreGatewayConnection
import com.discord.stores.StoreStream
import com.discord.utilities.persister.Persister
import com.discord.widgets.notice.NoticePopupChannel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.unreadchat.HeldReads
import com.github.yutaplug.fixes.unreadchat.OpenChannel
import rx.Subscription
import b.a.d.l as GatewayUsers
import b.a.e.d as Backgrounded

/**
 * Keeps Discord's own connection open for a while after leaving the app. Discord closes it as soon as the app is in the
 * background and nothing is registered as using it, like a call is: this registers itself as such. [KeepRunning] makes
 * Android leave the app running, and [AwayPresence] keeps push notifications coming.
 *
 * There's no wake lock. Once the phone sleeps deeply, the connection can be lost; it's checked, and made again if
 * needed, when the screen turns on.
 */
internal class StayConnectedFix :
    Fix(
        "StayConnected",
        "Stay connected in the background",
        "Discord stays connected for a while after you leave it, so chats and unread messages are up to date when you " +
            "come back. A silent notification shows while it does, with a button to disconnect.",
        warning = "This is experimental. It uses more battery and data, and you look online while it's connected, unless " +
            "you turn on \"Look offline while away\" in its options. Some phones' battery savers can still disconnect it.",
    ) {
    private enum class State { IDLE, IN_FRONT, AWAY }

    private val looksOffline = FixOption(
        "stayConnected_looksOffline",
        "Look offline while away",
        "Others see you as offline until you open Discord again, unless you're in a call or on Discord on a computer. " +
            "The status you picked stays the same.",
        false,
    )

    override val fixOptions get() = listOf(looksOffline)

    /** Read when you leave the app. */
    override fun onOptionChanged(option: FixOption) {}

    private val howLong = FixChoice(
        "stayConnected_howLong",
        "Stay connected for",
        "How long after you leave the app. A change counts from the next time you leave it.",
        listOf("30 minutes" to "30", "2 hours" to "120", "Always" to ALWAYS),
        "30",
    )

    override val fixChoices get() = listOf(howLong)

    /** Before Android 8, a notification has no settings of its own. */
    override val fixActions
        get() = if (Build.VERSION.SDK_INT < 26) {
            emptyList()
        } else {
            listOf(
                FixAction(
                    "Hide the notification",
                    "Opens Android's settings for it, where you can turn it off. Discord still stays connected.",
                ) { context ->
                    try {
                        KeepRunning.openSettings(context)
                    } catch (e: Throwable) {
                        logger.error("Couldn't open the notification's settings", e)
                        Utils.showToast("Couldn't open Android's settings")
                    }
                },
            )
        }

    /** Read when you leave the app. */
    override fun onChoiceChanged(choice: FixChoice) {}

    /** What Discord's list of the connection's users has, by which it's found there. Discord logs its name. */
    private val user = object {
        override fun toString() = "Fixes/StayConnected"
    }

    /** Main thread, like everything that changes it. */
    private var state = State.IDLE

    private val subscriptions = ArrayList<Subscription>()
    private val presence by lazy { AwayPresence(logger) { isOptionOn(looksOffline) } }
    private val reads by lazy { HeldReads(patcher) { Backgrounded.d.a() } }
    private val keepRunning by lazy { KeepRunning(logger) { end("disconnected from the notification") } }
    private val timer = AwayTimer({ end("time is up") }, { checkConnection() })

    override fun start(context: Context) {
        keepRunning.patch(patcher)
        reads.start()
        // Popups of messages that come in the meantime would wait and show one after another when you're back.
        patcher.patch(
            NoticePopupChannel::class.java.declaredMethods.first { it.name == "enqueue" },
            PreHook { call -> if (Backgrounded.a) call.result = null },
        )
        presence.start(patcher)
        subscriptions += Backgrounded.d.a().subscribe { Utils.mainThread.post { follow() } }
        subscriptions += StoreStream.getAuthentication().`observeIsAuthed$app_productionGoogleRelease`().subscribe {
            // Logged out in front, there's no connection to keep, and logging in goes on as before.
            if (this == false) Utils.mainThread.post { if (state == State.AWAY) end("logged out") }
        }
    }

    override fun stop(context: Context) {
        for (subscription in subscriptions) subscription.unsubscribe()
        subscriptions.clear()
        release()
        state = State.IDLE
        reads.stop()
        presence.stop()
    }

    private fun follow() {
        if (!started) return
        if (!Backgrounded.a) {
            if (state == State.IN_FRONT) return
            val wasAway = state == State.AWAY
            state = State.IN_FRONT
            timer.stop()
            keepRunning.stop()
            // From now, not when leaving: Discord looks at both together, and would close the connection in between.
            if (!wasAway) GatewayUsers.c.a(user)
            presence.set(false)
        } else if (state == State.IN_FRONT) {
            // "In the background" is also what it says before the first screen, which is left alone.
            leave()
        }
    }

    private fun leave() {
        if (!StoreStream.getAuthentication().isAuthed) return end("not logged in")
        val minutes = choiceOf(howLong).toIntOrNull()
        if (!keepRunning.start(minutes)) return end("the service didn't start")
        state = State.AWAY
        logger.info("Staying connected, ${if (minutes == null) "always" else "$minutes minutes"}")
        timer.start(minutes)
        presence.set(true)
        saveStores()
        if (!reads.followed) OpenChannel.setUpAgain(logger)
    }

    /** Back to what Discord does without the fix, which closes the connection itself if the app isn't in front. */
    private fun end(why: String) {
        if (state == State.IDLE) return
        logger.info("No longer staying connected: $why")
        release()
        state = State.IDLE
    }

    private fun release() {
        timer.stop()
        keepRunning.stop()
        if (state != State.IDLE) GatewayUsers.c.b(user)
    }

    /** Discord saves everything to the phone when it isn't used anymore, which it still is by its own rules. */
    private fun saveStores() = Utils.threadPool.execute {
        try {
            val companion = Persister::class.java.getDeclaredField("Companion").apply { isAccessible = true }.get(null)!!
            companion.javaClass.getDeclaredMethod("access\$persistAll", companion.javaClass)
                .apply { isAccessible = true }
                .invoke(null, companion)
        } catch (e: Throwable) {
            logger.error("Couldn't have Discord save its data", e)
        }
    }

    /** Has Discord notice now, not up to a minute after you open it, that the connection was lost while the phone slept. */
    private fun checkConnection() {
        try {
            val socket = StoreGatewayConnection::class.java.getDeclaredField("socket").apply { isAccessible = true }
                .get(StoreStream.getGatewaySocket()) as? GatewaySocket
            socket?.expeditedHeartbeat(ANSWER_MS, "screen turned on", true)
        } catch (e: Throwable) {
            logger.error("Couldn't check the connection", e)
        }
    }

    private companion object {
        const val ALWAYS = "always"

        /** How long Discord's server has to answer before the connection counts as lost and is made again. */
        const val ANSWER_MS = 4500L
    }
}
