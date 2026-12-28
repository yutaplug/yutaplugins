package com.github.yutaplug.fixes.modernprofile

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Logger
import com.discord.app.AppActivity
import com.discord.app.AppBottomSheet
import com.discord.models.presence.Presence
import com.discord.models.user.User
import com.discord.stores.StoreNavigation
import com.discord.stores.StoreStream
import com.discord.stores.StoreUserPresence
import com.discord.widgets.user.WidgetUserMutualGuilds
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.modernlayout.ModernColors
import com.github.yutaplug.fixes.modernlayout.ModernShapes
import com.github.yutaplug.fixes.modernlayout.SheetHandle
import com.lytefast.flexinput.R
import b.a.d.j as Screens

/**
 * Newer Discord's "Mutual Friends & Servers": a tab for each, with the rows of Discord's two screens for them on a card.
 * Its list is the sheet's own scrolling view, so long lists only make the rows on screen.
 */
internal class MutualsSheet : AppBottomSheet() {
    private val logger = Logger("Fixes/ModernProfile")

    private var tabs: List<Tab> = emptyList()
    private var list: RecyclerView? = null
    private var nothing: TextView? = null

    private class Tab(val title: TextView, val line: View, val rows: RecyclerView.Adapter<*>, val none: String)

    /** Not used: the sheet's view is made in [onCreateView]. */
    override fun getContentViewResId(): Int = 0

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val behind = ThemeUi.color(context, "colorBackgroundPrimary", 0xFF36393F.toInt())
        val root = LinearLayout(context)
        root.orientation = LinearLayout.VERTICAL
        root.background = LayerDrawable(arrayOf(ColorDrawable(behind), SheetHandle(context)))
        // The same height for both tabs, unless one is longer.
        root.minimumHeight = context.resources.displayMetrics.heightPixels / 2

        root.addView(
            TextView(context, null, 0, R.i.UiKit_TextView_H2_Bold).apply {
                text = "Mutual Friends & Servers"
                textSize = 18f
                gravity = Gravity.CENTER
                setTextColor(ModernColors.strong(context))
            },
            wide().apply {
                topMargin = ThemeUi.dp(context, 28)
                bottomMargin = ThemeUi.dp(context, 12)
            },
        )

        val userId = argumentsOrDefault.getLong(USER_ID)
        val friends = friendsOf(userId)
        val servers = serversOf(userId)
        val bar = LinearLayout(context)
        tabs = listOf(
            tab(
                bar,
                MutualTexts.friends(context, friends.size),
                FriendRows(friends, presences(), behind) { openProfile(it) },
                "no_mutual_friends",
            ),
            tab(
                bar,
                MutualTexts.servers(context, servers.size),
                ServerRows(servers) { openServer(it) },
                "no_mutual_guilds",
            ),
        )
        val side = ThemeUi.dp(context, 16)
        root.addView(bar, wide().apply { setMargins(side, 0, side, 0) })
        root.addView(
            View(context).apply { setBackgroundColor(ModernColors.line(context)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ThemeUi.dp(context, 1))),
        )

        nothing = TextView(context, null, 0, R.i.UiKit_TextView).apply {
            gravity = Gravity.CENTER
            setPadding(side, 3 * side, side, 3 * side)
            setTextColor(ThemeUi.color(context, "colorHeaderSecondary", currentTextColor))
        }.also { root.addView(it, wide()) }
        list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            setPadding(side, side, side, side)
        }.also { root.addView(it, wide()) }

        pick(tabs[if (argumentsOrDefault.getBoolean(SERVERS)) 1 else 0])
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (view.parent as? View)?.let { ModernShapes.roundTop(it, ThemeUi.dp(view.context, 24)) }
    }

    override fun onDestroyView() {
        tabs = emptyList()
        list = null
        nothing = null
        super.onDestroyView()
    }

    private fun wide() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun tab(bar: LinearLayout, text: CharSequence, rows: RecyclerView.Adapter<*>, none: String): Tab {
        val context = bar.context
        val title = TextView(context, null, 0, R.i.UiKit_TextView_Semibold)
        title.text = text
        title.textSize = 14f
        title.gravity = Gravity.CENTER
        val ends = ThemeUi.dp(context, 14)
        title.setPadding(0, ends, 0, ends)
        val line = View(context)
        val round = ThemeUi.dp(context, 3).toFloat()
        line.background = GradientDrawable().apply {
            cornerRadii = floatArrayOf(round, round, round, round, 0f, 0f, 0f, 0f)
            setColor(ModernColors.accent(context))
        }
        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.addView(title, wide())
        column.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 3)))
        bar.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val tab = Tab(title, line, rows, none)
        column.setOnClickListener { pick(tab) }
        return tab
    }

    private fun pick(tab: Tab) {
        for (each in tabs) {
            val context = each.title.context
            val picked = each === tab
            each.line.visibility = if (picked) View.VISIBLE else View.INVISIBLE
            each.title.setTextColor(
                if (picked) ModernColors.accent(context) else ThemeUi.color(context, "colorHeaderSecondary", Color.LTGRAY),
            )
            (each.title.parent as View).isSelected = picked
        }
        val empty = tab.rows.itemCount == 0
        list?.visibility = if (empty) View.GONE else View.VISIBLE
        list?.adapter = tab.rows
        nothing?.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) nothing?.setText(ThemeUi.resourceId(tab.none, "string"))
    }

    // region who and which

    private fun friendsOf(userId: Long): List<User> {
        val users = StoreStream.getUsers().users
        val found = ArrayList<User>()
        for (id in MutualFriends.of(userId) ?: return found) users[id]?.let { found.add(it) }
        return found
    }

    /** What Discord's own screen lists, in the order of your servers. */
    private fun serversOf(userId: Long): List<WidgetUserMutualGuilds.Model.Item> {
        val model = WidgetUserMutualGuilds.Model(
            StoreStream.getUserProfile().getUserProfile(userId),
            StoreStream.getGuildsSorted().orderedGuilds,
            StoreStream.getUsers().users[userId],
            StoreStream.getGuilds().members,
        )
        return model.list.filter { it.guild != null }
    }

    private fun presences(): Map<*, *> = try {
        presencesGetter?.invoke(StoreStream.getPresences()) as? Map<*, *>
    } catch (e: Throwable) {
        logger.warn("Couldn't read your friends' status: $e")
        null
    } ?: emptyMap<Long, Presence>()

    // endregion

    // region opening them

    /** Closes this and the profile under it: Discord opens no profile while another one is still there. */
    private fun closeAll(): FragmentManager {
        val manager = parentFragmentManager
        for (fragment in ArrayList(manager.fragments)) (fragment as? WidgetUserSheet)?.dismiss()
        dismiss()
        try {
            manager.executePendingTransactions()
        } catch (e: Throwable) {
            logger.error("Couldn't close the profile", e)
        }
        return manager
    }

    private fun openProfile(userId: Long) = WidgetUserSheet.show(userId, closeAll())

    private fun openServer(guildId: Long) {
        val activity = requireActivity()
        closeAll()
        StoreStream.getGuildSelected().set(guildId)
        if (activity is AppActivity.Main) {
            navigation.selectHomeTab(StoreNavigation.PanelAction.CLOSE, true)
        } else {
            // From another screen, back to the home screen as Discord does it.
            Screens.c(activity, false, Intent().addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), 2)
        }
    }

    // endregion

    companion object {
        private const val USER_ID = "fixes_user_id"
        private const val SERVERS = "fixes_servers"

        private val navigation by lazy {
            (StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion).tabsNavigation
        }

        /** There are two with this name, which Kotlin can't tell apart. */
        private val presencesGetter by lazy {
            StoreUserPresence::class.java.declaredMethods
                .firstOrNull { it.name == "getPresences" && it.returnType == Map::class.java && it.parameterTypes.isEmpty() }
        }

        fun open(manager: FragmentManager, userId: Long, servers: Boolean) {
            val sheet = MutualsSheet()
            sheet.arguments = Bundle().apply {
                putLong(USER_ID, userId)
                putBoolean(SERVERS, servers)
            }
            sheet.show(manager, MutualsSheet::class.java.name)
        }
    }
}
