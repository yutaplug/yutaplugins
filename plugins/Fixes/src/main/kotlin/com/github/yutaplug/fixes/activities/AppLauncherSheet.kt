package com.github.yutaplug.fixes.activities

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.widgets.BottomSheet
import com.aliucord.wrappers.ChannelWrapper
import com.discord.models.commands.Application
import com.discord.models.commands.ApplicationCommand
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.discord.views.SearchInputView
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.frecents.FrecencyStore
import com.github.yutaplug.fixes.messageapps.AppTarget
import com.github.yutaplug.fixes.slashcommands.BotLooks
import com.github.yutaplug.fixes.slashcommands.CommandIds
import com.github.yutaplug.fixes.slashcommands.CommandIndex
import com.github.yutaplug.fixes.slashcommands.CommandModels
import com.github.yutaplug.fixes.updater.UpdaterUi
import com.lytefast.flexinput.R
import java.lang.ref.WeakReference
import java.util.Locale
import b.f.g.e.s as CenterCrop

/**
 * Newer Discord's app launcher: apps and their commands, and activities, in one sheet. Its home lists your recent
 * commands, the apps of the server (or DM) you're in, then the app directory's Promoted apps and categories; the
 * search box finds commands, apps here and apps in the directory. Tapping an app opens its page (Play for an activity,
 * its commands); tapping a command puts it in the chat box. In a call it shows activities only, with those running.
 */
internal class AppLauncherSheet(private val channelId: Long = 0L) : BottomSheet() {
    private val logger = Logger("Fixes/Activities")

    /** An app with commands here, as the command index lists it, and as Discord's chat box takes it. */
    private class HereApp(
        val app: CommandIndex.App,
        val model: Application,
        val commands: List<ApplicationCommand>,
        /** Its bot's name and picture here, as newer Discord shows them ([BotLooks]). */
        val name: String,
        val iconUrl: String?,
    ) {
        val id: Long = app.id.toLongOrNull() ?: 0L

        val asDirectoryApp = DirectoryApp(
            id,
            name,
            null,
            app.json.optString("description"),
            app.json.optString("flags").toLongOrNull() ?: 0L,
            emptyList(),
            iconUrl,
        )
    }

    private class Running(val app: ActivityApp, val players: Int)

    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private var header: View? = null
    private var search: SearchInputView? = null

    @Volatile private var open = false

    private var inCall = false
    private var guildId: Long? = null

    private var loaded = false
    private var sections: List<DirectorySection>? = null
    private var here: List<HereApp> = emptyList()
    private var running: List<Running> = emptyList()

    private var query = ""
    private var searchedFor = ""
    private var searchResults: List<DirectoryApp>? = null
    private val searchRun = Runnable { searchDirectory() }

    private var recentsExpanded = false

    @Volatile private var askedForBots = false

    private val refreshLooks = Runnable {
        if (!open) return@Runnable
        here = here.map { HereApp(it.app, it.model, it.commands, BotLooks.nameOf(it.app, guildId), BotLooks.iconOf(it.app, guildId)) }
        if (page == null) render()
    }

    /** The app whose page is shown, or null for the home. */
    private var page: DirectoryApp? = null

    private val onRecents: () -> Unit = { if (open && loaded && page == null && query.isEmpty()) render() }

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        if (channelId == 0L) {
            // Android brought the sheet back without its channel (after the app was closed in the background).
            dismiss()
            return
        }
        open = true
        val context = requireContext()
        val channel = StoreStream.getChannels().getChannel(channelId)
        inCall = ActivityLauncher.needsCall(channelId)
        guildId = channel?.let { ChannelWrapper(it).guildId }?.takeIf { it != 0L }
        header = header(context, channel?.let { ChannelWrapper(it).name } ?: "")?.also { addView(it) }
        search = searchBox(context)?.also { addView(it) }
        status = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
            text = "Loading apps…"
            background = null
        }
        addView(status)
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(list)
        FrecencyStore.addListener(onRecents)
        Utils.threadPool.execute { load() }
    }

    override fun onDestroyView() {
        open = false
        FrecencyStore.removeListener(onRecents)
        Utils.mainThread.removeCallbacks(searchRun)
        Utils.mainThread.removeCallbacks(refreshLooks)
        super.onDestroyView()
    }

    // region loading

    private fun load() {
        val directory = try {
            LauncherApi.sections()
        } catch (e: Throwable) {
            logger.warn("Couldn't load the app directory: ${e.message}")
            null
        }
        val apps = if (inCall) emptyList() else appsHere()
        // Running ones may be apps the directory doesn't list.
        val known = HashMap<Long, ActivityApp>()
        directory?.forEach { section -> section.apps.forEach { known[it.id] = it.asActivity() } }
        val runningNow = ActivityInstances.inChannel(channelId).mapNotNull { instance ->
            val app = known[instance.applicationId] ?: ActivityApi.app(instance.applicationId) ?: return@mapNotNull null
            Running(app, instance.userIds.size)
        }
        Utils.mainThread.post {
            if (!open) return@post
            sections = directory
            here = apps
            running = runningNow
            loaded = true
            render()
            // Bots asked for from the gateway: their server names and avatars once they've come.
            if (askedForBots) Utils.mainThread.postDelayed(refreshLooks, BOTS_WAIT_MS)
        }
    }

    /** The apps with commands in this channel, the same ones the slash command picker lists. */
    private fun appsHere(refresh: Boolean = false): List<HereApp> = try {
        val place = AppTarget(CommandIndex.SLASH, 0L, channelId, guildId ?: 0L, "").place()
        val apps = CommandIndex.appsAt(place, refresh).apps
        // Bots Discord hasn't loaded as members: their server names come for the next time the launcher opens.
        if (BotLooks.loadMembers(guildId, apps) > 0) askedForBots = true
        apps.mapNotNull { app ->
            try {
                HereApp(
                    app,
                    CommandModels.domainApp(app, guildId),
                    CommandModels.pickableCommands(app.commands),
                    BotLooks.nameOf(app, guildId),
                    BotLooks.iconOf(app, guildId),
                )
            } catch (e: Throwable) {
                logger.warn("Skipped app ${app.name}: $e")
                null
            }
        }
    } catch (e: Throwable) {
        logger.warn("Couldn't load this channel's apps: ${e.message}")
        emptyList()
    }

    /** The directory's search, a moment after typing stops. */
    private fun searchDirectory() {
        val wanted = query
        if (wanted.isEmpty() || wanted == searchedFor) return
        searchedFor = wanted
        Utils.threadPool.execute {
            val found = try {
                LauncherApi.search(wanted, guildId)
            } catch (e: Throwable) {
                logger.warn("Couldn't search the app directory: ${e.message}")
                emptyList()
            }
            Utils.mainThread.post {
                if (!open || query != wanted) return@post
                searchResults = found
                if (page == null) render()
            }
        }
    }

    // endregion

    // region drawing

    private fun render() {
        if (!loaded) return
        val context = list.context
        list.removeAllViews()
        updateHeader()
        page?.let {
            search?.visibility = View.GONE
            renderPage(context, it)
            return
        }
        search?.visibility = View.VISIBLE
        if (query.isNotEmpty()) renderSearch(context) else renderHome(context)
    }

    private fun renderHome(context: Context) {
        val canPlay = !inCall || ActivityLauncher.inCall(channelId)
        setStatus(
            when {
                !canPlay -> "Join the call to start or join an activity."
                sections == null && here.isEmpty() -> "Couldn't load the apps. Try again in a moment."
                else -> ""
            },
        )
        if (running.isNotEmpty()) {
            list.addView(sectionTitle(context, "Playing now"))
            for (item in running) {
                val players = if (item.players == 1) "1 player · Tap to join" else "${item.players} players · Tap to join"
                list.addView(row(context, item.app.name, players, item.app.iconUrl, false) { play(item.app) })
            }
        }
        if (!inCall) renderRecents(context)
        val hereApps = here.filter { it.id != 0L }
        if (hereApps.isNotEmpty()) {
            list.addView(sectionTitle(context, if (guildId != null) "In This Server" else "In This Chat"))
            list.addView(
                strip(context) { strip ->
                    for (item in hereApps) {
                        strip.addView(chip(context, item.name, null, item.asDirectoryApp.iconUrl) { openPage(item.asDirectoryApp) })
                    }
                },
            )
        }
        for (section in sections.orEmpty()) {
            // In a call only activities can be used.
            val apps = if (inCall) section.apps.filter { it.isActivity } else section.apps
            if (apps.isEmpty()) continue
            list.addView(sectionTitle(context, section.title))
            if (section.promoted) {
                grid(context, apps)
            } else {
                val group = group(context)
                for (app in apps) group.addView(row(context, app.name, app.description, app.iconUrl, true) { openPage(app) })
                list.addView(group)
            }
        }
    }

    /** Your most used commands that can be used here: a strip, or all of them as rows after View. */
    private fun renderRecents(context: Context) {
        val keys = FrecencyStore.view?.recentCommands ?: return
        val found = ArrayList<Pair<HereApp, ApplicationCommand>>()
        for (key in keys) {
            val (id, path) = CommandPicker.parseKey(key)
            for (item in here) {
                val command = item.commands.firstOrNull { CommandPicker.matches(it, id, path) } ?: continue
                found.add(item to command)
                break
            }
        }
        if (found.isEmpty()) return
        list.addView(
            sectionTitle(context, "Recents", if (recentsExpanded) "Hide" else "View") {
                recentsExpanded = !recentsExpanded
                render()
            },
        )
        if (recentsExpanded) {
            val group = group(context)
            for ((item, command) in found) {
                val row = row(context, "/${command.name}", item.name, item.asDirectoryApp.iconUrl, false) { pick(item, command) }
                CommandIds.copyOnHold(row, command)
                group.addView(row)
            }
            list.addView(group)
            return
        }
        list.addView(
            strip(context) { strip ->
                for ((item, command) in found.take(RECENTS_IN_STRIP)) {
                    val chip = chip(context, command.name, item.name, item.asDirectoryApp.iconUrl) { pick(item, command) }
                    CommandIds.copyOnHold(chip, command)
                    strip.addView(chip)
                }
            },
        )
    }

    private fun renderSearch(context: Context) {
        val wanted = query.lowercase(Locale.ROOT)
        setStatus("")
        var shown = 0
        if (!inCall) {
            val commands = ArrayList<Pair<HereApp, ApplicationCommand>>()
            for (item in here) {
                for (command in item.commands) {
                    if (commands.size >= SEARCH_COMMANDS) break
                    if (command.name.lowercase(Locale.ROOT).contains(wanted)) commands.add(item to command)
                }
            }
            if (commands.isNotEmpty()) {
                list.addView(sectionTitle(context, "Commands"))
                val group = group(context)
                for ((item, command) in commands) {
                    val row = row(context, "/${command.name}", item.name, item.asDirectoryApp.iconUrl, false) { pick(item, command) }
                    CommandIds.copyOnHold(row, command)
                    group.addView(row)
                }
                list.addView(group)
                shown += commands.size
            }
        }
        val apps = LinkedHashMap<Long, DirectoryApp>()
        for (item in here) if (item.name.lowercase(Locale.ROOT).contains(wanted)) apps[item.id] = item.asDirectoryApp
        for (app in searchResults.orEmpty()) if (!apps.containsKey(app.id) && (!inCall || app.isActivity)) apps[app.id] = app
        if (apps.isNotEmpty()) {
            list.addView(sectionTitle(context, "Apps"))
            val group = group(context)
            for (app in apps.values) group.addView(row(context, app.name, app.description, app.iconUrl, true) { openPage(app) })
            list.addView(group)
            shown += apps.size
        }
        if (shown == 0) setStatus(if (searchedFor == query) "Nothing matches \"$query\"" else "Searching…")
    }

    /** An app's page: its icon, name and description, Play for an activity, its commands here, or a way to add it. */
    private fun renderPage(context: Context, app: DirectoryApp) {
        setStatus("")
        val side = ThemeUi.dp(context, 16)
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(side, ThemeUi.dp(context, 8), side, ThemeUi.dp(context, 8))
        }
        val (icon, title, description) = rowParts(context) ?: return
        MGImages.setRoundingParams(icon, ThemeUi.dp(context, 16).toFloat(), false, null, null, null)
        MGImages.setImage(icon, app.iconUrl)
        top.addView(icon, LinearLayout.LayoutParams(ThemeUi.dp(context, 64), ThemeUi.dp(context, 64)))
        title.text = app.name
        title.setPadding(0, 0, 0, 0)
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        top.addView(
            title,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ThemeUi.dp(context, 16) },
        )
        list.addView(top)
        if (app.description.isNotEmpty()) {
            description.text = app.description
            description.maxLines = 6
            description.ellipsize = TextUtils.TruncateAt.END
            description.setPadding(side, 0, side, ThemeUi.dp(context, 8))
            list.addView(description, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val item = here.firstOrNull { it.id == app.id }
        val buttons = ArrayList<View>()
        if (app.isActivity && ActivityLauncher.canPlayIn(channelId)) {
            buttons.add(UpdaterUi.button(context, "Play", UpdaterUi.Kind.PRIMARY) { play(app.asActivity()) })
        }
        // Like newer Discord, any app that isn't here yet can be added (activities too: their Entry Point command then works).
        if (item == null) {
            // Blurple when it's the only way forward, grey next to Play.
            val kind = if (buttons.isEmpty()) UpdaterUi.Kind.PRIMARY else UpdaterUi.Kind.SECONDARY
            buttons.add(UpdaterUi.button(context, "Add App", kind) { addApp(app) })
        }
        if (buttons.isNotEmpty()) {
            list.addView(
                UpdaterUi.buttonRow(context, buttons).apply { setPadding(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8)) },
            )
        }
        val commands = item?.commands.orEmpty().filter { !inCall }
        if (commands.isNotEmpty()) {
            list.addView(sectionTitle(context, "Commands"))
            val group = group(context)
            for (command in commands) {
                val row = row(context, "/${command.name}", command.description, null, false) { pick(item!!, command) }
                CommandIds.copyOnHold(row, command)
                group.addView(row)
            }
            list.addView(group)
        }
    }

    private fun setStatus(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    // endregion

    // region actions

    private fun openPage(app: DirectoryApp) {
        page = app
        render()
    }

    private fun play(app: ActivityApp) {
        val screen = activity ?: return
        FrecencyStore.appUsed(app.id)
        dismiss()
        ActivityLauncher.start(screen, app, channelId)
    }

    /** Puts the command in the chat box, as if it was picked after typing /. */
    private fun pick(item: HereApp, command: ApplicationCommand) {
        if (CommandPicker.pick(item.model, command)) {
            dismiss()
        } else {
            Utils.showToast("Open the chat to use /${command.name}")
        }
    }

    /** Adds the app to your account (its commands then work everywhere), after asking. */
    private fun addApp(app: DirectoryApp) {
        val dialog = ConfirmDialog()
            .setTitle("Add ${app.name}?")
            .setDescription("${app.name} is added to your apps, so its commands can be used in every server and DM.")
        dialog.setOnOkListener {
            dialog.dismiss()
            Utils.threadPool.execute {
                val error = try {
                    ActivityApi.addToAccount(app.id)
                    null
                } catch (e: Throwable) {
                    e.message ?: "Couldn't add it"
                }
                val apps = if (error == null) appsHere(refresh = true) else null
                Utils.mainThread.post {
                    if (error != null) Utils.showToast(error)
                    if (!open) return@post
                    apps?.let { here = it }
                    render()
                }
            }
        }
        dialog.show(parentFragmentManager, "FixesAddApp")
    }

    // endregion

    // region views

    /** The select menu sheet's header: "Apps" (or the app's name on its page), the channel, and Back on a page. */
    private fun header(context: Context, channelName: String): View? = try {
        val sheet = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_select_component_bottom_sheet", "layout"), null) as ViewGroup
        val view = sheet.findViewById<ViewGroup>(Utils.getResId("widget_sheet_component_bottom_sheet_header", "id"))
        sheet.removeView(view)
        view.findViewById<TextView>(Utils.getResId("widget_sheet_component_bottom_sheet_subtitle", "id"))?.apply {
            text = channelName
            visibility = if (channelName.isEmpty()) View.GONE else View.VISIBLE
        }
        view.findViewById<TextView>(Utils.getResId("widget_sheet_component_bottom_sheet_select", "id"))?.apply {
            // Its width is 0 in the layout (it relies on the text it was given), so it's sized to its text here.
            layoutParams = layoutParams.apply { width = ViewGroup.LayoutParams.WRAP_CONTENT }
            text = "Back"
            setOnClickListener {
                page = null
                render()
            }
        }
        view
    } catch (e: Throwable) {
        logger.error("Couldn't build the header", e)
        null
    }

    private fun updateHeader() {
        val view = header ?: return
        view.findViewById<TextView>(Utils.getResId("widget_sheet_component_bottom_sheet_placeholder", "id"))?.text =
            page?.name ?: if (inCall) "Activities" else "Apps"
        view.findViewById<View>(Utils.getResId("widget_sheet_component_bottom_sheet_select", "id"))?.visibility =
            if (page != null) View.VISIBLE else View.GONE
    }

    /** Discord's own search box. */
    private fun searchBox(context: Context): SearchInputView? = try {
        val box = SearchInputView(context, null)
        box.setHint(if (inCall) "Search activities" else "Search Apps & Commands")
        val field = box.editText as EditText
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val typed = text?.toString() ?: ""
                // Shows or hides the box's clear button.
                box.b(typed)
                val trimmed = typed.trim()
                if (trimmed == query) return
                query = trimmed
                searchResults = null
                searchedFor = ""
                Utils.mainThread.removeCallbacks(searchRun)
                if (trimmed.isNotEmpty()) Utils.mainThread.postDelayed(searchRun, SEARCH_DELAY_MS)
                render()
            }
        })
        val side = ThemeUi.dp(context, 16)
        box.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8)) }
        box
    } catch (e: Throwable) {
        logger.error("Couldn't add the search box", e)
        null
    }

    /** A section's title, with a link on the right (like Recents' View) when [link] is given. */
    private fun sectionTitle(context: Context, title: String, link: String? = null, onLink: (() -> Unit)? = null): View {
        val label = TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply { text = title }
        if (link == null) return label
        val line = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        line.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_Semibold).apply {
                text = link
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(ThemeUi.color(context, "colorTextLink", -0xa9852b))
                val pad = ThemeUi.dp(context, 16)
                setPadding(pad, ThemeUi.dp(context, 8), pad, ThemeUi.dp(context, 8))
                setOnClickListener { onLink?.invoke() }
            },
        )
        return line
    }

    /** The select menu row's icon, title and description, taken out of it to build other things with. */
    private fun rowParts(context: Context): Triple<SimpleDraweeView, TextView, TextView>? = try {
        val row = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_select_component_bottom_sheet_item", "layout"), list, false) as ViewGroup
        val icon = row.findViewById<SimpleDraweeView>(Utils.getResId("select_component_sheet_item_icon", "id"))
        val title = row.findViewById<TextView>(Utils.getResId("select_component_sheet_item_title", "id"))
        val description = row.findViewById<TextView>(Utils.getResId("select_component_sheet_item_description", "id"))
        row.removeView(icon)
        row.removeView(title)
        row.removeView(description)
        Triple(icon, title, description)
    } catch (e: Throwable) {
        logger.error("Couldn't build an item", e)
        null
    }

    /** A row of Discord's select menu sheet: icon, name and a line under it, and an arrow when it opens a page. */
    private fun row(context: Context, title: String, line: String?, iconUrl: String?, opens: Boolean, onTap: () -> Unit): View {
        val row = LayoutInflater.from(context)
            .inflate(Utils.getResId("widget_select_component_bottom_sheet_item", "layout"), list, false)
        fun <T : View> part(name: String): T? = row.findViewById(Utils.getResId(name, "id"))
        part<TextView>("select_component_sheet_item_title")?.text = title
        part<TextView>("select_component_sheet_item_description")?.apply {
            text = line ?: ""
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = if (line.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        part<CompoundButton>("select_component_sheet_item_selected")?.apply {
            val arrow = Utils.getResId("ic_chevron_down_white_12dp", "drawable")
            if (opens && arrow != 0) {
                setButtonDrawable(arrow)
                rotation = -90f
            } else {
                visibility = View.GONE
            }
        }
        part<View>("select_component_sheet_item_divider")?.visibility = View.GONE
        part<SimpleDraweeView>("select_component_sheet_item_icon")?.let { icon ->
            if (iconUrl == null) {
                icon.visibility = View.GONE
            } else {
                val size = ThemeUi.dp(context, 32)
                icon.layoutParams = icon.layoutParams.apply {
                    width = size
                    height = size
                }
                MGImages.setRoundingParams(icon, ThemeUi.dp(context, 8).toFloat(), false, null, null, null)
                MGImages.setImage(icon, iconUrl)
            }
        }
        row.setOnClickListener { onTap() }
        return row
    }

    /** Rows grouped on a rounded card, like newer Discord's lists. */
    private fun group(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = card(context)
        clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            val side = ThemeUi.dp(context, 16)
            setMargins(side, 0, side, ThemeUi.dp(context, 8))
        }
    }

    /** A strip that scrolls sideways, filled by [fill]. */
    private fun strip(context: Context, fill: (LinearLayout) -> Unit): View {
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val side = ThemeUi.dp(context, 16)
            setPadding(side, 0, side - ThemeUi.dp(context, 8), ThemeUi.dp(context, 8))
        }
        fill(content)
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(content)
        }
    }

    /** A card in a strip: an icon, a name and a smaller line under it. */
    private fun chip(context: Context, title: String, line: String?, iconUrl: String?, onTap: () -> Unit): View {
        val chip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = card(context)
            pressable(this)
            val pad = ThemeUi.dp(context, 12)
            setPadding(pad, ThemeUi.dp(context, 10), pad + ThemeUi.dp(context, 4), ThemeUi.dp(context, 10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
                .apply { marginEnd = ThemeUi.dp(context, 8) }
            setOnClickListener { onTap() }
        }
        val (icon, name, under) = rowParts(context) ?: return chip
        val size = ThemeUi.dp(context, 36)
        MGImages.setRoundingParams(icon, ThemeUi.dp(context, 10).toFloat(), false, null, null, null)
        MGImages.setImage(icon, iconUrl)
        chip.addView(icon, LinearLayout.LayoutParams(size, size))
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        for (text in listOf(name, under)) {
            text.setPadding(0, 0, 0, 0)
            text.maxLines = 1
            text.ellipsize = TextUtils.TruncateAt.END
            text.maxWidth = ThemeUi.dp(context, 160)
        }
        name.text = title
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        texts.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (!line.isNullOrEmpty()) {
            under.text = line
            under.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            texts.addView(under, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        chip.addView(texts, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ThemeUi.dp(context, 10) })
        return chip
    }

    /** Promoted apps: cards with their banner and name, two to a line. */
    private fun grid(context: Context, apps: List<DirectoryApp>) {
        val side = ThemeUi.dp(context, 16)
        val gap = ThemeUi.dp(context, 8)
        var index = 0
        while (index < apps.size) {
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(side, 0, side, gap)
            }
            var column = 0
            while (column < GRID_COLUMNS) {
                val cell = if (index < apps.size) promotedCard(context, apps[index]) else View(context)
                index++
                line.addView(
                    cell,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (column > 0) marginStart = gap },
                )
                column++
            }
            list.addView(line)
        }
    }

    /**
     * A card's picture: the first of the activity's [cover] ("" for none), its banners and its icon that loads. A cover
     * that isn't known yet ([cover] null) is asked for, and the picture set again once it's there.
     */
    private fun setBanner(banner: ImageView, app: DirectoryApp, cover: String?) {
        val urls = ArrayList<String>(4)
        if (!cover.isNullOrEmpty()) urls.add(cover)
        urls.addAll(app.bannerUrls)
        app.iconUrl?.let { urls.add(it) }
        MGImages.setImage(banner, urls)
        if (cover != null) return
        val view = WeakReference(banner)
        Utils.threadPool.execute {
            val found = LauncherApi.activityCover(app.id) ?: return@execute
            Utils.mainThread.post { if (open) view.get()?.let { setBanner(it, app, found) } }
        }
    }

    private fun promotedCard(context: Context, app: DirectoryApp): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = card(context)
            clipToOutline = true
            pressable(this)
            setOnClickListener { openPage(app) }
        }
        val (banner, name, _) = rowParts(context) ?: return card
        MGImages.setScaleType(banner, CenterCrop.l)
        setBanner(banner, app, if (app.isActivity) LauncherApi.knownCover(app.id) else "")
        card.addView(banner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 96)))
        name.text = app.name
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        val pad = ThemeUi.dp(context, 12)
        name.setPadding(pad, pad, pad, pad)
        card.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card
    }

    /** The rounded background of cards, in the color of the chat box's round buttons. */
    private fun card(context: Context) = GradientDrawable().apply {
        cornerRadius = ThemeUi.dp(context, 8).toFloat()
        setColor(ThemeUi.color(context, "colorBackgroundSecondaryAlt", -0xd2cfca))
    }

    /** Discord's pressed highlight on top of a card (foregrounds need Android 6). */
    private fun pressable(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val value = TypedValue()
        if (view.context.theme.resolveAttribute(Utils.getResId("bg_pressed_highlight", "attr"), value, true) && value.resourceId != 0) {
            view.foreground = view.context.getDrawable(value.resourceId)
        }
    }

    // endregion

    private companion object {
        const val GRID_COLUMNS = 2
        const val RECENTS_IN_STRIP = 10
        const val SEARCH_COMMANDS = 20
        const val SEARCH_DELAY_MS = 400L
        const val BOTS_WAIT_MS = 2_500L
    }
}
