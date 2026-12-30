package com.github.yutaplug.fixes.slashcommands

import android.content.Context
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.api.CommandsAPI
import com.aliucord.patcher.Hook
import com.aliucord.patcher.InsteadHook
import com.aliucord.patcher.PreHook
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.api.commands.GuildApplicationCommands
import com.discord.models.commands.Application
import com.discord.utilities.icon.IconUtils
import com.discord.widgets.chat.input.autocomplete.ApplicationCommandAutocompletable
import com.discord.widgets.chat.input.autocomplete.ApplicationPlaceholder
import com.discord.widgets.chat.input.autocomplete.adapter.AutocompleteItemViewHolder
import com.discord.widgets.chat.input.autocomplete.adapter.CommandHeaderViewHolder
import com.discord.stores.StoreApplicationCommands
import com.discord.stores.StoreApplicationInteractions
import com.discord.stores.StoreGatewayConnection
import com.discord.stores.StoreStream
import com.discord.utilities.user.UserUtils
import com.discord.widgets.chat.input.models.ApplicationCommandData
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Locale

/**
 * Bot slash commands. Discord 126.21 asked the gateway for them (opcode 24, Request Guild Application Commands)
 * and listed them from the GUILD_APPLICATION_COMMANDS_UPDATE answer; Discord took that opcode out, so the list
 * stayed empty. Commands now come from the application command index current Discord uses ([CommandIndex]):
 * - In servers, each request Discord makes on the gateway (the apps, a page of commands, a search, recently used
 *   commands) is answered here instead, in the same form, so Discord's own picker works as it did.
 * - DMs and group DMs had no commands besides the built-in ones (only a bot's DM tried, through an endpoint that
 *   needs the bot's own token now). They get their index too: the bot's commands, and apps added to the group.
 * - Apps installed to your account (user apps) are listed wherever their commands can be used.
 * Sending a command already used the current interaction format.
 */
internal class SlashCommandsFix :
    Fix(
        "SlashCommandsFix",
        "Slash commands",
        "Brings back bot slash commands: type / to see and use the commands of the server's bots, of a bot in its " +
            "DM, and of apps added to your account or to a group DM, like newer Discord. With Developer Mode on, hold a " +
            "command to copy its ID.",
    ) {
    override val alsoReplaces get() = listOf("SlashCommandsFixBeta", "ForceSlashCommandsFixNOW")

    private val store: StoreApplicationCommands get() = StoreStream.getApplicationCommands()

    override fun start(context: Context) {
        CommandIndex.start(java.io.File(context.cacheDir, "SlashCommands"))
        patchGatewayRequests()
        patchPrivateChannels()
        patchReconnect()
        BotDmSearch(patcher).start()
        ImageOptions(patcher).start()
        MentionPicks(patcher).start()
        CommandIds.patch(patcher)
        // An app's picture in the command picker: its bot's avatar in this server, like newer Discord, when it has one.
        // Runs once per picker header or row drawn.
        patcher.patch(
            IconUtils::class.java.getDeclaredMethod("getApplicationIcon", Application::class.java, Int::class.javaPrimitiveType),
            Hook { call ->
                val app = call.args[0] as Application
                if (app.builtIn) return@Hook
                val botId = app.bot?.id?.takeIf { it > 0 } ?: app.id
                BotLooks.pictureOf(botId, StoreStream.getGuildSelected().selectedGuildId)?.let { call.result = it }
            },
        )
        patchPickerNames()
        patchThinkingAvatar()
        // After Discord lists a server's apps (from the answer above).
        patcher.patch(
            StoreApplicationCommands::class.java.getDeclaredMethod("handleApplicationCommandsUpdate", GuildApplicationCommands::class.java),
            Hook { placeAliucordSection() },
        )
        // Tapping Aliucord's section: load the built-in commands the way Discord does for its own built-in section
        // (they hold Aliucord's), then show Aliucord's part of them.
        patcher.patch(
            StoreApplicationCommands::class.java.getDeclaredMethod(
                "requestInitialApplicationCommands",
                java.lang.Long::class.java,
                java.lang.Long::class.java,
                java.lang.Boolean.TYPE,
            ),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args[1] != CommandsAPI.ALIUCORD_APP_ID) return
                    val builtIn = StoreApplicationCommands.`access$getBuiltInCommandsProvider$p`(store).builtInApplication.id
                    param.args[1] = builtIn
                    jumpingToAliucord.set(true)
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val jumping = jumpingToAliucord.get() == true
                    jumpingToAliucord.set(false)
                    if (!jumping || param.args[2] == true) return
                    // The list scrolls to the section of the app it was opened for.
                    jumpedAppField.set(store, CommandsAPI.ALIUCORD_APP_ID)
                }
            },
        )
    }

    private val jumpingToAliucord = ThreadLocal<Boolean>()

    private val jumpedAppField by lazy {
        StoreApplicationCommands::class.java.getDeclaredField("jumpedApplicationId").apply { isAccessible = true }
    }

    /**
     * Aliucord adds its plugins' commands to the picker's built-in commands, and its "Aliucord" section to the app
     * list it shows, but not to the store's own list, so Discord has no place for it: tapping it jumped to the top
     * of the list (often the Aliucord bot, first by name). It's given the place where the built-in commands start,
     * so the jump loads them, as for Discord's own built-in section. Runs on the store thread.
     */
    private fun placeAliucordSection() {
        try {
            val s = store
            @Suppress("UNCHECKED_CAST")
            val indexes = indexesField.get(s) as MutableMap<Long, Int>
            indexes[CommandsAPI.ALIUCORD_APP_ID] = remoteCountField.getInt(s)
        } catch (e: Throwable) {
            logger.warn("Could not place the Aliucord section: $e")
        }
    }

    private val indexesField by lazy {
        StoreApplicationCommands::class.java.getDeclaredField("applicationCommandIndexes").apply { isAccessible = true }
    }
    private val remoteCountField by lazy {
        StoreApplicationCommands::class.java.getDeclaredField("numRemoteCommands").apply { isAccessible = true }
    }

    override fun stop(context: Context) {
        CommandIndex.clear()
        BotLooks.clear()
    }

    /**
     * The app's name in the picker's headers and on the right of its rows, as its bot is named ([BotLooks]). Set when
     * they're drawn (once per header or row shown), so a bot Discord loads later is named right then.
     */
    private fun patchPickerNames() {
        val headerBinding = CommandHeaderViewHolder::class.java.getDeclaredField("binding").apply { isAccessible = true }
        val headerName = headerBinding.type.getDeclaredField("c").apply { isAccessible = true }
        patcher.patch(
            CommandHeaderViewHolder::class.java.getDeclaredMethod("bind", ApplicationPlaceholder::class.java),
            Hook { call ->
                val app = (call.args[0] as ApplicationPlaceholder).application
                val name = serverName(app) ?: return@Hook
                (headerName.get(headerBinding.get(call.thisObject)) as? TextView)?.text = name
            },
        )
        val rowBinding = AutocompleteItemViewHolder::class.java.getDeclaredField("binding").apply { isAccessible = true }
        val rowName = rowBinding.type.getDeclaredField("f").apply { isAccessible = true }
        patcher.patch(
            AutocompleteItemViewHolder::class.java.getDeclaredMethod("bindCommand", ApplicationCommandAutocompletable::class.java),
            Hook { call ->
                val app = (call.args[0] as ApplicationCommandAutocompletable).application ?: return@Hook
                val name = serverName(app) ?: return@Hook
                (rowName.get(rowBinding.get(call.thisObject)) as? TextView)?.text = name.uppercase(Locale.getDefault())
            },
        )
    }

    /**
     * Ensures the local "is thinking..." message created when sending a slash command has the bot's avatar
     * even if the bot user wasn't in StoreUsers yet when the command list was first built.
     */
    private fun patchThinkingAvatar() {
        val method = StoreApplicationInteractions::class.java.declaredMethods.firstOrNull {
            it.name == "sendApplicationCommand" && it.parameterTypes.size == 7
        } ?: return
        patcher.patch(
            method,
            PreHook { call ->
                val data = call.args[3] as? ApplicationCommandData ?: return@PreHook
                val app = data.application
                if (app.builtIn) return@PreHook
                val bot = app.bot ?: return@PreHook
                if (bot.a()?.a() != null) return@PreHook
                val user = BotLooks.user(bot.id) ?: return@PreHook
                if (user.avatar.isNullOrEmpty()) return@PreHook
                val apiUser = UserUtils.INSTANCE.synthesizeApiUser(user)
                call.args[3] = data.copy(
                    app.copy(app.id, app.name, app.icon, app.iconRes, app.commandCount, apiUser, app.builtIn),
                    data.applicationCommand,
                    data.values,
                    data.validInputs,
                )
            },
        )
    }

    /** The bot's name in the server in front, when Discord knows the bot. */
    private fun serverName(app: Application): String? {
        if (app.builtIn) return null
        val botId = app.bot?.id?.takeIf { it > 0 } ?: app.id
        return BotLooks.nameOf(botId, StoreStream.getGuildSelected().selectedGuildId)
    }

    // region servers (and recently used commands)

    private fun patchGatewayRequests() {
        patcher.patch(
            StoreGatewayConnection::class.java.getDeclaredMethod(
                "requestApplicationCommands",
                java.lang.Long.TYPE,
                String::class.java,
                java.lang.Boolean.TYPE,
                String::class.java,
                Integer::class.java,
                Integer.TYPE,
                List::class.java,
            ),
            InsteadHook { call ->
                val guildId = call.args[0] as Long
                val nonce = call.args[1] as String
                val wantsApps = call.args[2] as Boolean
                val query = call.args[3] as String?
                val offset = call.args[4] as Int? ?: 0
                val limit = call.args[5] as Int

                @Suppress("UNCHECKED_CAST")
                val ids = call.args[6] as List<String>?
                val place = placeFor(guildId)
                Utils.threadPool.execute { answer(place, guildId, nonce, wantsApps, query, offset, limit, ids, 0) }
                true
            },
        )
    }

    /** Answers a gateway command request as GUILD_APPLICATION_COMMANDS_UPDATE did. */
    private fun answer(
        place: CommandIndex.Place?,
        guildId: Long,
        nonce: String,
        wantsApps: Boolean,
        query: String?,
        offset: Int,
        limit: Int,
        ids: List<String>?,
        retry: Int,
    ) {
        val loaded = try {
            if (place == null) CommandIndex.Loaded(emptyList(), true) else CommandIndex.appsAt(place, refresh = wantsApps)
        } catch (e: Throwable) {
            logger.warn("Could not load commands: $e")
            CommandIndex.Loaded(emptyList(), false)
        }
        val apps = loaded.apps
        if (wantsApps) BotLooks.loadMembers(guildId, apps)
        // Not everything could be loaded (often right after starting): answer with what there is, and again once
        // it loads. Discord takes the second answer while it's still waiting on that request.
        if (!loaded.complete && retry < MAX_RETRIES) {
            Utils.mainThread.postDelayed({
                Utils.threadPool.execute { answer(place, guildId, nonce, wantsApps, query, offset, limit, ids, retry + 1) }
            }, RETRY_DELAY_MS * (retry + 1))
        }
        val all = CommandIndex.commandsOf(apps)
        val commands = when {
            wantsApps -> emptyList()
            ids != null -> all.filter { it.optString("id") in ids }
            query != null -> matching(all, query, limit)
            else -> page(all, offset, limit)
        }
        val json = JSONObject()
            .put("nonce", nonce)
            .put("guild_id", guildId.toString())
            .put("updated_at", 0)
            .put("applications", if (wantsApps) JSONArray(apps.map { CommandModels.appJson(it, guildId.takeIf { id -> id > 0 }) }) else JSONArray())
            .put("application_commands", JSONArray(commands.map { CommandModels.commandJson(it) }))
        val update = GsonUtils.gsonRestApi.fromJson(json.toString(), GuildApplicationCommands::class.java)
        onStoreThread { store.handleApplicationCommandsUpdate(update) }
    }

    // endregion

    // region DMs and group DMs

    private fun patchPrivateChannels() {
        // The apps (the list on the left of the picker).
        val requestApps = lambda("requestApplications")
        patcher.patch(
            requestApps.invoke,
            Hook { call ->
                val guildId = requestApps.field("guildId").get(call.thisObject) as Long?
                listedFor = if (positive(guildId)) guildId!! else StoreStream.getChannelsSelected().selectedChannel?.k() ?: 0L
                if (positive(guildId)) return@Hook
                val place = privatePlace() ?: return@Hook
                val nonce = StoreApplicationCommands.`access$getApplicationNonce$p`(store)
                Utils.threadPool.execute {
                    val loaded = load(place, refresh = true)
                    val apps = loaded.apps
                    // Asked again once it loads, while this DM is still open.
                    if (!loaded.complete && privateRetries < MAX_RETRIES) {
                        privateRetries++
                        Utils.mainThread.postDelayed({ if (privatePlace()?.channelId == place.channelId) store.requestApplications(null) }, RETRY_DELAY_MS * privateRetries)
                    } else if (loaded.complete) {
                        privateRetries = 0
                    }
                    onStoreThread {
                        if (StoreApplicationCommands.`access$getApplicationNonce$p`(store) != nonce) return@onStoreThread
                        // Discord only shows a channel's apps when the command list's server is unset or 0, or with
                        // the "Use Application Commands" permission there, which a DM has no entry for. Opening the
                        // list in a server leaves that server set, so the DM's apps vanished until a restart.
                        StoreApplicationCommands.`access$setDiscoverGuildId$p`(store, 0L)
                        val builtIns = StoreApplicationCommands.`access$getBuiltInCommandsProvider$p`(store)
                        val list = ArrayList<Application>()
                        list.add(builtIns.frecencyApplication)
                        for (app in apps) list.add(CommandModels.domainApp(app))
                        list.add(builtIns.builtInApplication)
                        StoreApplicationCommands.`access$handleGuildApplicationsUpdate`(store, list)
                        placeAliucordSection()
                    }
                }
            },
        )
        // A bot's DM: Discord listed the bot with no way to load its commands; list it like any other DM.
        patcher.patch(
            StoreApplicationCommands::class.java.getDeclaredMethod("handleDmUserApplication", com.discord.models.user.User::class.java),
            InsteadHook { _ ->
                store.requestApplications(null)
                null
            },
        )

        // A page of commands (the picker's list).
        val requestPage = lambda("requestApplicationCommands")
        patcher.patch(
            requestPage.invoke,
            InsteadHook { call ->
                val lambda = call.thisObject
                val guildId = requestPage.field("guildId").get(lambda) as Long?
                val place = if (positive(guildId)) null else privatePlace()
                if (place == null) return@InsteadHook XposedBridge.invokeOriginalMethod(call.method, call.thisObject, call.args)
                if (StoreApplicationCommands.`access$isLoadingDiscoveryCommands$p`(store)) return@InsteadHook null
                val offset = requestPage.field("offset").get(lambda) as Int
                val limit = requestPage.field("limit").get(lambda) as Int
                // 0, not null: Discord only loads more of the list (scrolling) while it's set, and 0 keeps the DM's apps
                // shown (see the apps request above).
                StoreApplicationCommands.`access$setDiscoverGuildId$p`(store, 0L)
                StoreApplicationCommands.`access$setDiscoverApplicationId$p`(store, requestPage.field("applicationId").get(lambda) as Long?)
                StoreApplicationCommands.`access$setLoadingDiscoveryCommands$p`(store, true)
                Utils.threadPool.execute {
                    val commands = page(CommandIndex.commandsOf(load(place, refresh = false).apps), offset, limit)
                    onStoreThread { StoreApplicationCommands.`access$handleDiscoverCommandsUpdate`(store, CommandModels.domainCommands(commands)) }
                }
                null
            },
        )

        // Typing after the / (/name): commands matching it.
        val requestQuery = lambda("requestApplicationCommandsQuery")
        patcher.patch(
            requestQuery.invoke,
            Hook { call ->
                if (positive(requestQuery.field("guildId").get(call.thisObject) as Long?)) return@Hook
                val place = privatePlace() ?: return@Hook
                val query = requestQuery.field("query").get(call.thisObject) as String
                Utils.threadPool.execute {
                    val commands = matching(CommandIndex.commandsOf(load(place, refresh = false).apps), query, QUERY_LIMIT)
                    onStoreThread {
                        if (StoreApplicationCommands.`access$getQuery$p`(store) != query) return@onStoreThread
                        StoreApplicationCommands.`access$handleQueryCommandsUpdate`(store, CommandModels.domainCommands(commands))
                    }
                }
            },
        )
    }

    @Volatile private var privateRetries = 0

    /** The server (or DM channel) the picker's apps were last asked for. */
    @Volatile private var listedFor = 0L

    /**
     * While Discord is reconnecting (like when a notification opens the app), it doesn't ask for the apps of a server
     * you open, only notes to do it once connected, and it does that after the app's first connection only. The apps
     * then stayed the last server's: this server's other bots had no name or picture in the suggestions, and of their
     * commands with the same name (like /ban) only one showed, as Discord took them for one bot's. Asked for here once
     * it's connected again. Runs once per connection.
     */
    private fun patchReconnect() {
        val askedFirst = StoreApplicationCommands::class.java.getDeclaredField("initialApplicationsRequested").apply { isAccessible = true }
        patcher.patch(
            StoreApplicationCommands::class.java.getDeclaredMethod("handleConnectionReady", java.lang.Boolean.TYPE),
            PreHook { call ->
                // The first time, Discord asks by itself.
                if (call.args[0] != true || !askedFirst.getBoolean(call.thisObject)) return@PreHook
                val channel = StoreStream.getChannelsSelected().selectedChannel ?: return@PreHook
                val guildId = channel.i()
                if (listedFor == (if (guildId > 0) guildId else channel.k())) return@PreHook
                // Asks only while connected, which Discord notes in the call this runs before.
                Utils.mainThread.post { store.requestApplications(guildId.takeIf { it > 0 }) }
            },
        )
    }

    private fun load(place: CommandIndex.Place, refresh: Boolean): CommandIndex.Loaded =
        try {
            CommandIndex.appsAt(place, refresh)
        } catch (e: Throwable) {
            logger.warn("Could not load commands: $e")
            CommandIndex.Loaded(emptyList(), false)
        }

    // endregion

    // region places

    /** Where a request for [guildId] is for: that server, or (0, for recently used commands) a DM in front. */
    private fun placeFor(guildId: Long): CommandIndex.Place? {
        if (guildId <= 0) return privatePlace()
        val channel = StoreStream.getChannelsSelected().selectedChannel
        val channelId = if (channel != null && channel.i() == guildId) channel.k() else 0L
        return CommandIndex.Place.Server(guildId, channelId)
    }

    /** The DM or group DM in front, if that's where you are. */
    private fun privatePlace(): CommandIndex.Place.Private? {
        val channel = StoreStream.getChannelsSelected().selectedChannel ?: return null
        val type = channel.D()
        if (type != DM && type != GROUP_DM) return null
        val other = if (type == DM) com.discord.api.channel.ChannelUtils.a(channel) else null
        val botId = if (other != null && other.isBot) other.id else 0L
        return CommandIndex.Place.Private(channel.k(), botId, hasIndex = type == GROUP_DM || botId != 0L)
    }

    private fun positive(id: Long?) = id != null && id > 0

    // endregion

    // region conversion to Discord's models

    /** Commands whose name (or "name subcommand") starts with [query], at most [limit]. */
    private fun matching(all: List<JSONObject>, query: String, limit: Int): List<JSONObject> {
        val wanted = query.trim().lowercase(Locale.ROOT)
        val first = wanted.substringBefore(' ')
        val out = ArrayList<JSONObject>()
        for (cmd in all) {
            if (out.size >= limit) break
            if (CommandModels.nameOf(cmd).lowercase(Locale.ROOT).startsWith(first)) out.add(cmd)
        }
        return out
    }

    private fun page(all: List<JSONObject>, offset: Int, limit: Int): List<JSONObject> {
        if (offset >= all.size || limit <= 0) return emptyList()
        val start = Math.max(0, offset)
        return all.subList(start, Math.min(all.size, start + limit))
    }

    // endregion

    // region Discord internals

    /** One of the store's request lambdas (`StoreApplicationCommands$<name>$1`): its invoke() and captured values. */
    private class Lambda(val type: Class<*>) {
        val invoke: Method = type.declaredMethods.first { it.name == "invoke" && it.parameterTypes.isEmpty() && it.returnType == Void.TYPE }
        private val fields = HashMap<String, Field>()

        fun field(name: String): Field = fields.getOrPut(name) { type.getDeclaredField("\$" + name).apply { isAccessible = true } }
    }

    private fun lambda(method: String) = Lambda(Class.forName("com.discord.stores.StoreApplicationCommands\$$method\$1"))

    private fun onStoreThread(block: () -> Unit) {
        StoreApplicationCommands.`access$getDispatcher$p`(store).schedule(block)
    }

    // endregion

    private companion object {
        const val DM = 1
        const val GROUP_DM = 3
        const val QUERY_LIMIT = 20
        const val MAX_RETRIES = 3
        const val RETRY_DELAY_MS = 4000L
    }
}
