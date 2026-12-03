package com.github.yutaplug.fixes.activities

import androidx.fragment.app.FragmentActivity
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.wrappers.ChannelWrapper
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.messageapps.AppTarget
import com.github.yutaplug.fixes.slashcommands.CommandIndex
import org.json.JSONObject

/**
 * Starts or joins an activity in a channel (a voice channel's call, or a text channel or DM's chat): Discord is asked to
 * put you in it, and answers with an instance update that has you in it, which is when the activity opens.
 */
internal object ActivityLauncher {
    private val logger = Logger("Fixes/Activities")

    /** The start being waited for, so a second tap doesn't start another. */
    private var waitingFor: Pair<Long, Long>? = null
    private var waitListener: ((ActivityInstance) -> Unit)? = null
    private val giveUp = Runnable { stopWaiting()?.let { Utils.showToast("Couldn't start ${it.name}: Discord didn't answer") } }
    private var waitingApp: ActivityApp? = null

    /** Whether you're in [channelId]'s call, which starting or joining an activity there needs. */
    fun inCall(channelId: Long): Boolean = try {
        StoreStream.getVoiceChannelSelected().selectedVoiceChannelId == channelId
    } catch (_: Throwable) {
        false
    }

    /** Whether activities in [channelId] are played in its call (voice and stage channels), not in its chat. */
    fun needsCall(channelId: Long): Boolean {
        val channel = StoreStream.getChannels().getChannel(channelId) ?: return false
        val type = ChannelWrapper(channel).type
        return type == TYPE_VOICE || type == TYPE_STAGE
    }

    /**
     * Whether activities can be played in [channelId] at all: text channels, DMs, group DMs and voice channels (in a
     * server, with Use Activities).
     */
    fun canPlayIn(channelId: Long): Boolean {
        val channel = StoreStream.getChannels().getChannel(channelId) ?: return false
        val wrapped = ChannelWrapper(channel)
        if (wrapped.type !in PLAYABLE_TYPES) return false
        if (wrapped.guildId == 0L) return true
        val permissions = StoreStream.getPermissions().permissionsByChannel[channelId] ?: return false
        return permissions and USE_ACTIVITIES != 0L
    }

    /** Main thread. */
    fun start(screen: FragmentActivity, app: ActivityApp, channelId: Long) {
        if (needsCall(channelId) && !inCall(channelId)) {
            Utils.showToast("Join the call to play ${app.name}")
            return
        }
        val me = StoreStream.getUsers().me?.id ?: return
        ActivityInstances.joined(app.id, channelId, me)?.let { running ->
            ActivityWindow.open(screen, app, running)
            return
        }
        if (waitingFor == Pair(app.id, channelId)) return
        if (needsCall(channelId)) {
            // In a call: Discord starts it, or puts you in the one running there.
            send(screen, app, channelId, me) { ActivityApi.launch(channelId, app.id) }
            return
        }
        // In a chat, Discord refuses that ("Cannot execute action on this channel type"): an activity is started there
        // by its app's Entry Point command, which needs the app in the server or on your account.
        val guildId = StoreStream.getChannels().getChannel(channelId)?.let { ChannelWrapper(it).guildId }?.takeIf { it != 0L }
        Utils.threadPool.execute {
            val command = entryPoint(app, channelId, guildId)
            Utils.mainThread.post {
                if (command != null) {
                    send(screen, app, channelId, me) { ActivityApi.runEntryPoint(app.id, command, channelId, guildId) }
                } else {
                    offerToAdd(screen, app, channelId, guildId, me)
                }
            }
        }
    }

    /** The app's Entry Point command usable in [channelId], from the same lists as the slash command picker. */
    private fun entryPoint(app: ActivityApp, channelId: Long, guildId: Long?): JSONObject? = try {
        val place = AppTarget(ActivityApi.ENTRY_POINT, 0L, channelId, guildId ?: 0L, "").place()
        CommandIndex.appsAt(place, refresh = true, commandType = ActivityApi.ENTRY_POINT).apps
            .firstOrNull { it.id == app.id.toString() }?.commands?.firstOrNull()
    } catch (e: Throwable) {
        logger.warn("Couldn't look up ${app.name}'s entry point: ${e.message}")
        null
    }

    /** Asks whether to add the app to your account (as newer Discord does before its first start), then starts it. */
    private fun offerToAdd(screen: FragmentActivity, app: ActivityApp, channelId: Long, guildId: Long?, me: Long) {
        val dialog = ConfirmDialog()
        dialog.setTitle("Add ${app.name}?")
            .setDescription(
                "To play ${app.name} here, it has to be added to your apps first, like on newer Discord. It can then " +
                    "be used in any chat, and removed in Settings > Authorized Apps.",
            )
            .setOnOkListener {
                dialog.dismiss()
                Utils.showToast("Adding ${app.name}…")
                Utils.threadPool.execute {
                    val failed = try {
                        ActivityApi.addToAccount(app.id)
                        null
                    } catch (e: Throwable) {
                        e.message ?: "Failed"
                    }
                    // Fresh lists, with the app in them now.
                    CommandIndex.clear()
                    val command = if (failed == null) entryPoint(app, channelId, guildId) else null
                    Utils.mainThread.post {
                        when {
                            failed != null -> Utils.showToast("Couldn't add ${app.name}: $failed")
                            command == null -> Utils.showToast("${app.name} can't be started in this chat")
                            else -> send(screen, app, channelId, me) {
                                ActivityApi.runEntryPoint(app.id, command, channelId, guildId)
                            }
                        }
                    }
                }
            }
            .show(screen.supportFragmentManager, "FixesActivityAdd")
    }

    /** Runs [request] (which asks Discord to start the activity) and opens the activity once you're in it. */
    private fun send(screen: FragmentActivity, app: ActivityApp, channelId: Long, me: Long, request: () -> Unit) {
        stopWaiting()
        waitingFor = Pair(app.id, channelId)
        waitingApp = app
        val listener: (ActivityInstance) -> Unit = { changed ->
            if (changed.applicationId == app.id && changed.channelId == channelId && changed.userIds.contains(me)) {
                stopWaiting()
                val front = OpenActivities.front() as? FragmentActivity ?: screen
                ActivityWindow.open(front, app, changed)
            }
        }
        waitListener = listener
        ActivityInstances.listeners.add(listener)
        Utils.mainThread.postDelayed(giveUp, WAIT_MS)
        Utils.showToast("Starting ${app.name}…")
        Utils.threadPool.execute {
            try {
                request()
            } catch (e: Throwable) {
                logger.warn("Couldn't start ${app.name} in $channelId: ${e.message}")
                Utils.mainThread.post {
                    if (waitingFor == Pair(app.id, channelId)) {
                        stopWaiting()
                        Utils.showToast("Couldn't start ${app.name}: ${e.message}")
                    }
                }
            }
        }
    }

    /** Stops waiting for a start; returns the app that was being started. */
    fun stopWaiting(): ActivityApp? {
        Utils.mainThread.removeCallbacks(giveUp)
        waitListener?.let { ActivityInstances.listeners.remove(it) }
        waitListener = null
        waitingFor = null
        val app = waitingApp
        waitingApp = null
        return app
    }

    private const val WAIT_MS = 15_000L

    private const val TYPE_VOICE = 2
    private const val TYPE_STAGE = 13

    /** Text, DM, voice and group DM channels. */
    private val PLAYABLE_TYPES = setOf(0, 1, 2, 3)

    /** USE_EMBEDDED_ACTIVITIES. */
    private const val USE_ACTIVITIES = 1L shl 39
}
