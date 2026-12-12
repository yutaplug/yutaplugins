package com.github.yutaplug.fixes.friendstabs

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.models.user.User
import com.discord.views.SearchInputView
import com.discord.views.segmentedcontrol.CardSegment
import com.discord.views.segmentedcontrol.SegmentedControlContainer
import com.discord.widgets.friends.FriendsListViewModel
import com.discord.widgets.friends.WidgetFriendsList
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.SegmentedTabs
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.friendnicknames.FriendNicknamesFix
import com.google.android.material.appbar.AppBarLayout
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap

/**
 * Newer Discord's Friends screen: a search box and Online / All / Pending tabs, both pinned under the title.
 *
 * The list stays Discord's: its view model's `getVisibleItems` (what's shown, from the sections it computed) is
 * swapped for the open tab's part of those sections, narrowed to the friends whose friend nickname, display name or
 * username has the search in it.
 */
internal class FriendsTabsFix :
    Fix(
        "FriendsTabs",
        "Friends search and tabs",
        "Adds a search box and Online, All and Pending tabs to the Friends screen. The search looks through friend " +
            "nicknames, display names and usernames.",
    ) {
    private var query = ""
    private var model: WeakReference<FriendsListViewModel>? = null
    private val bars = Collections.newSetFromMap(WeakHashMap<LinearLayout, Boolean>())
    private val nameGetters = HashMap<Class<*>, Method?>()

    private val tab get() = settings.getInt(TAB_KEY, ONLINE)

    private val visibleItems: Method by lazy {
        FriendsListViewModel::class.java.getDeclaredMethod("getVisibleItems", FriendsListViewModel.ListSections::class.java)
    }
    private val regenerate: Method by lazy {
        FriendsListViewModel::class.java.getDeclaredMethod("generateLoadedItems", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patcher.patch(
            visibleItems,
            Hook { call ->
                val viewModel = call.thisObject as FriendsListViewModel
                if (model?.get() !== viewModel) model = WeakReference(viewModel)
                val sections = call.args[0] as FriendsListViewModel.ListSections
                try {
                    call.result = itemsFor(sections) ?: return@Hook
                    showPendingCount(sections.pendingHeaderItem?.count ?: 0)
                } catch (e: Throwable) {
                    logger.error("Couldn't sort the friends into tabs", e)
                }
            },
        )
        patcher.patch(
            WidgetFriendsList::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    addBar(call.args[0] as View)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the friends search and tabs", e)
                }
            },
        )
        refresh()
    }

    override fun stop(context: Context) {
        query = ""
        for (bar in ArrayList(bars)) (bar.parent as? ViewGroup)?.removeView(bar)
        bars.clear()
        nameGetters.clear()
        // Back to Discord's own list (the hook still runs during stop and now has nothing to change).
        refresh(keepTabs = false)
        model = null
    }

    private var showTabs = true

    // region list

    private fun itemsFor(sections: FriendsListViewModel.ListSections): List<FriendsListViewModel.Item>? {
        if (!showTabs) return null
        val out = ArrayList<FriendsListViewModel.Item>()
        val wanted = query.trim().lowercase(Locale.ROOT)
        when (tab) {
            PENDING -> {
                sections.contactSyncUpsell?.let { if (wanted.isEmpty()) out.add(it) }
                val requests = sections.pendingItems.filter { matches(it, wanted) }
                val header = sections.pendingHeaderItem
                if (header != null && requests.isNotEmpty()) {
                    // Every request: the tab is for them, so no "show more".
                    out.add(FriendsListViewModel.Item.PendingHeader(header.titleStringResId, requests.size, true, false))
                    out.addAll(requests)
                }
                val suggested = sections.suggestedFriendItems.filter { matches(it, wanted) }
                val suggestionsHeader = sections.suggestionsHeaderItem
                if (suggestionsHeader != null && suggested.isNotEmpty()) {
                    out.add(FriendsListViewModel.Item.SuggestedFriendsHeader(suggested.size, true, false))
                    out.addAll(suggested)
                }
            }
            else -> {
                val onlineTitle = Utils.getResId("friends_online_header", "string")
                // The friends come under their headers (online, then offline); each header is kept with its matches.
                var header: FriendsListViewModel.Item.Header? = null
                val matched = ArrayList<FriendsListViewModel.Item>()
                fun closeSection() {
                    val title = header
                    if (title != null && matched.isNotEmpty() && (tab == ALL || title.titleStringResId == onlineTitle)) {
                        out.add(FriendsListViewModel.Item.Header(title.titleStringResId, matched.size))
                        out.addAll(matched)
                    }
                    matched.clear()
                }
                for (item in sections.friendsItemsWithHeaders) {
                    if (item is FriendsListViewModel.Item.Header) {
                        closeSection()
                        header = item
                    } else if (matches(item, wanted)) {
                        matched.add(item)
                    }
                }
                closeSection()
            }
        }
        if (out.isEmpty()) {
            // Discord would show its "no friends yet" screen; say what happened instead.
            val empty = when {
                wanted.isNotEmpty() -> "no_results_found"
                tab == ONLINE -> "friends_empty_state_online"
                tab == PENDING -> "friends_empty_state_pending_friends_copy"
                else -> "friends_empty_state_all"
            }
            out.add(FriendsListViewModel.Item.Header(Utils.getResId(empty, "string"), 0))
        }
        return out
    }

    private fun matches(item: FriendsListViewModel.Item, wanted: String): Boolean {
        if (wanted.isEmpty()) return true
        val user: User = when (item) {
            is FriendsListViewModel.Item.Friend -> item.user
            is FriendsListViewModel.Item.PendingFriendRequest -> item.user
            is FriendsListViewModel.Item.SuggestedFriend -> item.suggestion.user
            else -> return false
        }
        if (user.username.lowercase(Locale.ROOT).contains(wanted)) return true
        displayName(user)?.let { if (it.lowercase(Locale.ROOT).contains(wanted)) return true }
        nickname(user.id)?.let { if (it.lowercase(Locale.ROOT).contains(wanted)) return true }
        return false
    }

    /** The display name, which Aliucord's installer adds to the user classes (not in the jar built against). */
    private fun displayName(user: User): String? {
        val type = user.javaClass
        val getter = if (nameGetters.containsKey(type)) {
            nameGetters[type]
        } else {
            val found = try {
                type.getMethod("getGlobalName")
            } catch (_: Throwable) {
                null
            }
            if (nameGetters.size < 16) nameGetters[type] = found
            found
        } ?: return null
        return try {
            getter.invoke(user) as String?
        } catch (_: Throwable) {
            null
        }
    }

    private fun nickname(userId: Long): String? =
        (plugin.fixes.firstOrNull { it is FriendNicknamesFix } as FriendNicknamesFix?)?.nicknameOf(userId)

    /** Shows the list again for the current tab and search, through Discord's own code. */
    private fun refresh(keepTabs: Boolean = true) {
        showTabs = keepTabs
        val viewModel = model?.get() ?: return
        Utils.mainThread.post {
            try {
                regenerate.invoke(viewModel, false)
            } catch (e: Throwable) {
                logger.error("Couldn't refresh the friends list", e)
            }
        }
    }

    // endregion

    // region bar

    private fun addBar(root: View) {
        val appBar = findAppBar(root) ?: return
        var i = 0
        while (i < appBar.childCount) if (bars.contains(appBar.getChildAt(i++))) return
        val context = appBar.context
        val bar = LinearLayout(context)
        bar.orientation = LinearLayout.VERTICAL
        val side = ThemeUi.dp(context, 16)

        val box = SearchInputView(context, null)
        box.setHint("Search friends")
        val field = box.editText as EditText
        if (query.isNotEmpty()) {
            field.setText(query)
            box.b(query)
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(text: Editable?) {
                val now = text?.toString() ?: ""
                box.b(now)
                if (now.trim() == query.trim()) {
                    query = now
                    return
                }
                query = now
                refresh()
            }
        })
        bar.addView(box)
        (box.layoutParams as? ViewGroup.MarginLayoutParams)?.setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 4))

        SegmentedTabs.make(context, TITLES)?.let { tabs ->
            tabs.setOnSegmentSelectedChangeListener { index ->
                tabs.setSelectedIndex(index)
                if (index != tab) {
                    settings.setInt(TAB_KEY, index)
                    refresh()
                }
            }
            tabs.a(tab)
            bar.addView(tabs)
            (tabs.layoutParams as? ViewGroup.MarginLayoutParams)?.setMargins(side, ThemeUi.dp(context, 4), side, ThemeUi.dp(context, 8))
        }
        appBar.addView(bar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bars.add(bar)
    }

    private fun findAppBar(root: View): AppBarLayout? {
        if (root is AppBarLayout) return root
        if (root !is ViewGroup) return null
        var i = 0
        while (i < root.childCount) {
            val child = root.getChildAt(i++)
            if (child is AppBarLayout) return child
        }
        return null
    }

    /** "Pending · 3" on the Pending tab while there are requests. */
    private fun showPendingCount(count: Int) {
        val title = if (count > 0) "${TITLES[PENDING]} · $count" else TITLES[PENDING]
        for (bar in bars) {
            var i = 0
            while (i < bar.childCount) {
                val tabs = bar.getChildAt(i++) as? SegmentedControlContainer ?: continue
                val segment = tabs.getChildAt(PENDING) as? CardSegment ?: continue
                if (segment.contentDescription != title) {
                    segment.setText(title)
                    segment.contentDescription = title
                }
            }
        }
    }

    // endregion

    private companion object {
        const val TAB_KEY = "friendsTab"
        const val ONLINE = 0
        const val ALL = 1
        const val PENDING = 2
        val TITLES = listOf("Online", "All", "Pending")
    }
}
