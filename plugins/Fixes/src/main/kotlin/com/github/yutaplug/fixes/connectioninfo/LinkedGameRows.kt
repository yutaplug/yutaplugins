package com.github.yutaplug.fixes.connectioninfo

import com.aliucord.Http
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.api.connectedaccounts.ConnectedAccount
import com.discord.widgets.user.profile.UserProfileConnectionsView
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.github.yutaplug.fixes.FixPatcher
import de.robv.android.xposed.XC_MethodHook
import org.json.JSONObject
import java.lang.ref.WeakReference

/** Adds [LinkedGames] to a profile's connections: asked for when the profile opens, like in the web client. */
internal class LinkedGameRows(private val logger: Logger) {
    private class Answer(val accounts: List<ConnectedAccount>, val games: List<LinkedGame>, val at: Long)

    /** By user id, for the last profiles opened. Only used on the main thread, like everything below. */
    private val answers = object : LinkedHashMap<Long, Answer>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Answer>?) = size > 50
    }
    private val asking = HashSet<Long>()

    /** The profile drawn last, to draw again when its answer comes. */
    private var sheet = WeakReference<WidgetUserSheet>(null)
    private var drawn = WeakReference<WidgetUserSheetViewModel.ViewState.Loaded>(null)

    @Volatile private var running = false

    private val connectionsField by lazy {
        WidgetUserSheetViewModel.ViewState.Loaded::class.java.getDeclaredField("connectionsViewState").apply { isAccessible = true }
    }
    private val drawSheet by lazy {
        WidgetUserSheet::class.java
            .getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java)
            .apply { isAccessible = true }
    }

    fun start(patcher: FixPatcher) {
        running = true
        // Before the profile is drawn, so whatever else looks at its connections sees these too.
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val state = param.args[0] as? WidgetUserSheetViewModel.ViewState.Loaded ?: return
                    try {
                        sheet = WeakReference(param.thisObject as WidgetUserSheet)
                        drawn = WeakReference(state)
                        val user = state.user
                        if (user.isBot) return
                        answers[user.id]?.let { add(it, state) }
                        ask(user.id)
                    } catch (e: Throwable) {
                        logger.error("Could not add linked game accounts", e)
                    }
                }
            },
        )
    }

    fun stop() {
        running = false
        answers.clear()
        asking.clear()
        sheet = WeakReference(null)
        drawn = WeakReference(null)
    }

    private fun add(answer: Answer, state: WidgetUserSheetViewModel.ViewState.Loaded) {
        if (answer.games.isEmpty()) return
        val before = state.connectionsViewState
        val rows = ArrayList<UserProfileConnectionsView.ConnectedAccountItem>()
        for (row in before.connectedAccountItems) {
            if (!LinkedGames.replaces(answer.games, row.connectedAccount.g())) rows.add(row)
        }
        for (account in answer.accounts) rows.add(UserProfileConnectionsView.ConnectedAccountItem(account))
        connectionsField.set(state, UserProfileConnectionsView.ViewState(true, before.showMutualGuildsAndFriends, rows))
    }

    private fun ask(userId: Long) {
        val known = answers[userId]
        if (known != null && System.currentTimeMillis() - known.at < FRESH_MS) return
        if (!asking.add(userId)) return
        Utils.threadPool.execute {
            // A failed one counts as an empty answer, so a profile that's drawn again doesn't ask right away again.
            val games = try {
                request(userId)
            } catch (e: Throwable) {
                logger.warn("Could not load linked game accounts: $e")
                null
            }
            val accounts = games.orEmpty().map { accountOf(it) }
            Utils.mainThread.post {
                asking.remove(userId)
                if (!running) return@post
                answers[userId] = if (games == null && known != null) {
                    Answer(known.accounts, known.games, System.currentTimeMillis())
                } else {
                    Answer(accounts, games.orEmpty(), System.currentTimeMillis())
                }
                if (accounts.isNotEmpty() && accounts != known?.accounts) drawAgain(userId)
            }
        }
    }

    private fun request(userId: Long): List<LinkedGame> =
        Http.Request.newDiscordRNRequest("/users/$userId/application-identities?with_profiles=true", "GET").use { request ->
            val response = request.setRequestTimeout(15_000).execute()
            if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}")
            LinkedGames.read(response.text())
        }

    private fun accountOf(game: LinkedGame): ConnectedAccount {
        val json = JSONObject().put("type", game.type).put("id", game.id).put("name", game.name)
        return GsonUtils.gsonRestApi.fromJson(json.toString(), ConnectedAccount::class.java)
    }

    private fun drawAgain(userId: Long) {
        val open = sheet.get() ?: return
        val state = drawn.get() ?: return
        if (state.user.id != userId || !open.isAdded || open.view == null) return
        try {
            drawSheet.invoke(open, state)
        } catch (e: Throwable) {
            logger.error("Could not show linked game accounts", e)
        }
    }

    private companion object {
        const val FRESH_MS = 60_000L
    }
}
