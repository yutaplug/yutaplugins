package com.github.yutaplug.fixes.discovery

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.discord.stores.StoreStream
import com.discord.utilities.guilds.GuildUtilsKt
import com.discord.views.GuildView
import com.discord.views.SearchInputView
import com.discord.views.directories.ServerDiscoveryItem
import com.discord.widgets.guilds.join.GuildJoinHelperKt
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.google.android.material.button.MaterialButton
import com.lytefast.flexinput.R

/**
 * Server Discovery, like newer Discord: the featured servers, a category's servers, or a search, as rows of Discord's
 * own server directory (icon, description, members online, and a Join button). Tapping a server previews it (Discord's
 * read-only "lurking" view, with its own Join bar); Join joins it right away and opens it.
 *
 * Run by Aliucord's page proxy: never checks isAdded or view, and shows dialogs on the activity (see CLAUDE.md).
 */
internal class DiscoveryPage : SettingsPage() {
    private val logger = Logger("Fixes/ServerDiscovery")

    private lateinit var results: LinearLayout
    private lateinit var status: TextView
    private var moreButton: MaterialButton? = null
    private var categoryValue: TextView? = null

    @Volatile private var open = false

    /** What's shown: a search (when not empty) within a category (when set). */
    private var query = ""
    private var category: DiscoveryCategory? = null
    private var categories: List<DiscoveryCategory> = emptyList()

    private var offset = 0
    private var loading = false

    /** Bumped for each new list, so the answer to an older request is dropped. */
    private var generation = 0

    private val searchLater = Runnable { restart() }

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        setActionBarTitle("Discover")
        val context = linearLayout.context
        linearLayout.setBackgroundColor(ThemeUi.color(context, "colorBackgroundPrimary", Color.DKGRAY))

        addSearchBox()
        categoryRow()
        status = TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText)
        addView(status)
        results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(results)
        addMoreButton()

        loadCategories()
        restart()
    }

    override fun onDestroyView() {
        open = false
        Utils.mainThread.removeCallbacks(searchLater)
        super.onDestroyView()
    }

    // region header

    /** Discord's own search box; a search starts once you stop typing for a moment. */
    private fun addSearchBox() {
        val context = linearLayout.context
        try {
            val box = SearchInputView(context, null)
            box.setHint("Explore servers")
            val field = box.editText as EditText
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                override fun afterTextChanged(text: Editable?) {
                    val typed = text?.toString() ?: ""
                    box.b(typed)
                    val wanted = typed.trim()
                    if (wanted == query) return
                    query = wanted
                    Utils.mainThread.removeCallbacks(searchLater)
                    Utils.mainThread.postDelayed(searchLater, SEARCH_DELAY_MS)
                }
            })
            addView(box)
            val side = ThemeUi.dp(context, 12)
            (box.layoutParams as? ViewGroup.MarginLayoutParams)?.setMargins(side, side, side, ThemeUi.dp(context, 4))
        } catch (e: Throwable) {
            logger.error("Couldn't add the search box", e)
        }
    }

    /** A row of Discord's Account settings: "Category", and the one picked. */
    private fun categoryRow() {
        try {
            val account = LayoutInflater.from(linearLayout.context)
                .inflate(Utils.getResId("widget_settings_account", "layout"), linearLayout, false)
            val row = account.findViewById<ViewGroup>(Utils.getResId("settings_account_tag_container", "id"))
            (row.parent as ViewGroup).removeView(row)
            row.findViewById<TextView>(Utils.getResId("settings_account_tag_label", "id")).text = "Category"
            val value = row.findViewById<TextView>(Utils.getResId("settings_account_tag_text", "id"))
            value.text = ALL
            categoryValue = value
            row.setOnClickListener { pickCategory() }
            addView(row)
        } catch (e: Throwable) {
            logger.error("Couldn't add the category row", e)
        }
    }

    private fun pickCategory() {
        val manager = ChannelListParts.activityOf(linearLayout.context)?.supportFragmentManager ?: return
        if (categories.isEmpty()) {
            Utils.showToast("The categories are still loading")
            loadCategories()
            return
        }
        val shown = categories
        SelectDialog().apply {
            title = "Category"
            items = (listOf(ALL) + shown.map { it.name }).toTypedArray()
            onResultListener = { which ->
                category = if (which == 0) null else shown[which - 1]
                categoryValue?.text = category?.name ?: ALL
                restart()
            }
        }.show(manager, "FixesDiscoveryCategory")
    }

    private fun loadCategories() {
        Utils.threadPool.execute {
            val found = try {
                DiscoveryApi.categories()
            } catch (e: Throwable) {
                logger.warn("Couldn't load the categories: $e")
                return@execute
            }
            Utils.mainThread.post { if (open) categories = found }
        }
    }

    /** "Load more", a copy of the directory's secondary (Joined) button, under the list. */
    private fun addMoreButton() {
        val context = linearLayout.context
        try {
            val item = LayoutInflater.from(context).inflate(Utils.getResId("directory_entry_list_item", "layout"), linearLayout, false) as ViewGroup
            val button = item.findViewById<MaterialButton>(Utils.getResId("server_discovery_item_button_joined", "id"))
            item.removeView(button)
            button.text = "Load more"
            button.visibility = View.GONE
            button.setOnClickListener { loadPage() }
            val side = ThemeUi.dp(context, 16)
            button.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(side, side / 2, side, side) }
            addView(button)
            moreButton = button
        } catch (e: Throwable) {
            logger.error("Couldn't add the Load more button", e)
        }
    }

    // endregion

    // region list

    /** Starts the list over for the current search and category. */
    private fun restart() {
        if (!open) return
        generation++
        offset = 0
        loading = false
        results.removeAllViews()
        moreButton?.visibility = View.GONE
        loadPage()
    }

    private fun loadPage() {
        if (loading) return
        loading = true
        val asked = generation
        val search = query
        val categoryId = category?.id
        val from = offset
        status.visibility = View.VISIBLE
        status.text = if (from == 0) "Loading servers…" else "Loading more servers…"
        moreButton?.visibility = View.GONE
        Utils.threadPool.execute {
            val page = try {
                if (search.isEmpty()) DiscoveryApi.list(categoryId, from) else DiscoveryApi.search(search, categoryId, from)
            } catch (e: Throwable) {
                logger.warn("Couldn't load servers: $e")
                Utils.mainThread.post { if (open && asked == generation) failed(e.message) }
                return@execute
            }
            Utils.mainThread.post { if (open && asked == generation) show(page) }
        }
    }

    private fun failed(reason: String?) {
        loading = false
        status.text = "Couldn't load servers" + (if (reason.isNullOrEmpty()) "" else ": $reason")
        // Trying again from where it stopped.
        if (offset > 0) moreButton?.visibility = View.VISIBLE
    }

    private fun show(page: DiscoveryPageResult) {
        loading = false
        offset += page.servers.size
        for (server in page.servers) row(server)?.let { results.addView(it) }
        if (results.childCount == 0) {
            status.text = if (query.isEmpty()) "No servers found here" else "No servers match \"$query\""
        } else {
            status.visibility = View.GONE
        }
        moreButton?.visibility = if (page.more) View.VISIBLE else View.GONE
    }

    /** One server, as a row of Discord's server directory. */
    private fun row(server: DiscoverableServer): View? {
        val context = linearLayout.context
        val item = try {
            LayoutInflater.from(context).inflate(Utils.getResId("directory_entry_list_item", "layout"), results, false) as ServerDiscoveryItem
        } catch (e: Throwable) {
            logger.error("Couldn't build a server row", e)
            return null
        }
        item.setTitle(server.name)
        item.setDescription(server.description)
        item.setMembers(server.members)
        item.setOnline(server.online)
        item.findViewById<GuildView>(Utils.getResId("server_discovery_item_image", "id"))
            ?.a(server.icon?.let { "https://cdn.discordapp.com/icons/${server.id}/$it.png?size=128" }, GuildUtilsKt.computeShortName(server.name))
        val joined = isMember(server.id)
        item.setJoinedGuild(joined)
        if (joined) {
            item.setJoinButtonOnClickListener(null)
            item.setJoinedButtonOnClickListener { openServer(server.id) }
        } else {
            item.setJoinedButtonOnClickListener(null)
            item.setJoinButtonOnClickListener { join(server) }
        }
        item.setOnClickListener { if (isMember(server.id)) openServer(server.id) else preview(server.id) }
        return item
    }

    // endregion

    // region actions

    private fun isMember(guildId: Long): Boolean {
        val me = StoreStream.getUsers().me?.id ?: return false
        // A server you're only previewing is in Discord's list too, but you're not a member of it.
        return StoreStream.getGuilds().getMember(guildId, me) != null
    }

    /** Discord's read-only preview of the server, with its own bar to join it. */
    private fun preview(guildId: Long) {
        val activity = ChannelListParts.activityOf(linearLayout.context)
        try {
            StoreStream.getLurking().startLurkingAndNavigate(guildId, null, activity ?: Utils.appActivity)
        } catch (e: Throwable) {
            logger.error("Couldn't preview the server", e)
            Utils.showToast("Couldn't open the server")
            return
        }
        activity?.onBackPressed()
    }

    /** Joins through Discord's own join helper (it asks for a captcha when Discord wants one), then opens it. */
    private fun join(server: DiscoverableServer) {
        val activity = ChannelListParts.activityOf(linearLayout.context) ?: return
        try {
            GuildJoinHelperKt.joinGuild(
                activity, server.id, false, null, null, null, DiscoveryPage::class.java,
                null, null, null,
            ) { _ ->
                Utils.showToast("Joined ${server.name}")
                openServer(server.id)
            }
        } catch (e: Throwable) {
            logger.error("Couldn't join the server", e)
            Utils.showToast("Couldn't join ${server.name}")
        }
    }

    private fun openServer(guildId: Long) {
        StoreStream.getGuildSelected().set(guildId)
        ChannelListParts.activityOf(linearLayout.context)?.onBackPressed()
    }

    // endregion

    private companion object {
        const val ALL = "All"
        const val SEARCH_DELAY_MS = 600L
    }
}
