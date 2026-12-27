package com.github.yutaplug.fixes.channellist

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.utils.RxUtils.await
import com.discord.restapi.RestAPIParams
import com.discord.stores.StoreStream
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.channels.list.WidgetChannelsListItemThreadActions
import com.discord.widgets.channels.list.items.ChannelListItem
import com.github.yutaplug.fixes.ThemeUi
import java.util.concurrent.ConcurrentHashMap

/** What the close DM, pinned DMs and favorite channels fixes share. */
internal object ChannelListParts {
    private val logger = Logger("Fixes/ChannelList")

    /**
     * The FAVORITED flag of a channel's notification override: what pins a channel to the top of its server's list,
     * or a DM to the top of the DM list (DMs in the private channels' settings, server id 0), synced with the official
     * apps. Favorites (the Favorites server) are separate, in the account's settings ([FavoriteList]).
     */
    const val FAVORITED = 1 shl 11

    /** Pins changed here and not yet confirmed by Discord's settings store, by channel id. */
    private val pending = ConcurrentHashMap<Long, Boolean>()

    // region rows

    /**
     * A row for the channel long-press sheet: a copy of its own Mute row, so it has the same padding, font and icon
     * spacing. Placed after the sheet's row [afterId] (or the Mute row), and reused when the sheet is shown again.
     */
    fun sheetRow(sheet: WidgetChannelsListItemChannelActions, id: Int, afterId: Int): TextView? =
        rowIn(sheet.view, "widget_channels_list_item_actions", "text_action_mute", id, afterId)

    /** The same for a thread's long-press sheet. */
    fun threadSheetRow(sheet: WidgetChannelsListItemThreadActions, id: Int, afterId: Int): TextView? =
        rowIn(sheet.view, "widget_channels_list_item_thread_actions", "channels_list_item_thread_actions_mute", id, afterId)

    /** The row [id] of the sheet [root], or a new copy of its row [copied] from the sheet's [layout], after [afterId]. */
    private fun rowIn(root: View?, layout: String, copied: String, id: Int, afterId: Int): TextView? {
        if (root == null) return null
        root.findViewById<TextView>(id)?.let { return it }
        val copiedId = Utils.getResId(copied, "id")
        val original = root.findViewById<View>(copiedId) ?: return null
        val container = original.parent as? ViewGroup ?: return null
        val template = LayoutInflater.from(root.context).inflate(Utils.getResId(layout, "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(copiedId) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = id
        val after = container.findViewById<View>(afterId)?.takeIf { it.parent === container } ?: original
        container.addView(row, container.indexOfChild(after) + 1)
        return row
    }

    /** The Mute row's own text color, kept from before a row was made red (rows are reused for other channels). */
    private val normalColors = java.util.WeakHashMap<TextView, android.content.res.ColorStateList>()

    /**
     * Sets [row]'s text and its icon (one of Discord's drawables), colored like the sheet's other icons: Discord's
     * Mute icon is white at 60% in the dark themes and grey (#4f545c) at 60% in the light one. [danger] makes the
     * row red, like Discord's other destructive actions.
     */
    fun label(row: TextView, text: String, icon: String, danger: Boolean = false) {
        row.text = text
        val normal = normalColors.getOrPut(row) { row.textColors }
        val red = ContextCompat.getColor(row.context, Utils.getResId("status_red", "color"))
        if (danger) row.setTextColor(red) else row.setTextColor(normal)
        val drawable = Utils.getResId(icon, "drawable").takeIf { it != 0 }?.let { ContextCompat.getDrawable(row.context, it) }?.mutate()
        drawable?.setTint(if (danger) red else iconColor())
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(drawable, null, null, null)
    }

    /** The color of the sheet's own icons. */
    fun iconColor(): Int =
        if (StoreStream.getUserSettingsSystem().theme == "light") 0x994F545C.toInt() else 0x99FFFFFF.toInt()

    /** The screen [context] belongs to (views' contexts are often wrapped), for showing dialogs on it. */
    fun activityOf(context: Context): androidx.fragment.app.FragmentActivity? {
        var current: Context? = context
        while (current != null) {
            if (current is androidx.fragment.app.FragmentActivity) return current
            current = (current as? android.content.ContextWrapper)?.baseContext
        }
        return null
    }

    // endregion

    // region pins

    fun isPinned(guildId: Long, channelId: Long): Boolean {
        val stored = flags(guildId, channelId) and FAVORITED != 0
        val wanted = pending[channelId] ?: return stored
        if (wanted == stored) pending.remove(channelId)
        return wanted
    }

    private fun flags(guildId: Long, channelId: Long): Int = try {
        StoreStream.getUserGuildSettings().guildSettings[guildId]?.getChannelOverride(channelId)?.flags ?: 0
    } catch (_: Throwable) {
        0
    }

    /**
     * Pins or unpins a channel ([guildId] 0 for DMs), like official Discord. The channel list updates when
     * Discord's settings store gets the change back from the gateway. [done] gets an error message, or null.
     */
    fun setPinned(context: Context, guildId: Long, channelId: Long, pinned: Boolean, done: (String?) -> Unit) {
        val old = flags(guildId, channelId)
        val flags = if (pinned) old or FAVORITED else old and FAVORITED.inv()
        pending[channelId] = pinned
        refreshList()
        Utils.threadPool.execute {
            val override = RestAPIParams.UserGuildSettings.ChannelOverride(null, flags)
            val (_, error) = RestAPI.getApi().updateUserGuildSettings(guildId, RestAPIParams.UserGuildSettings(channelId, override)).await()
            if (error != null) {
                pending.remove(channelId)
                logger.error("Couldn't update channel $channelId", error)
                refreshList()
            }
            Utils.mainThread.post { done(error?.let { it.message ?: "unknown error" }) }
        }
    }

    /**
     * Every pinned server channel, by server: the FAVORITED overrides in Discord's settings store, with the
     * changes made here that it hasn't confirmed yet.
     */
    fun pinnedByGuild(): Map<Long, Set<Long>> {
        val found = HashMap<Long, MutableSet<Long>>()
        val settings = try {
            StoreStream.getUserGuildSettings().guildSettings
        } catch (_: Throwable) {
            emptyMap()
        }
        for ((guildId, guild) in settings) {
            if (guildId == 0L) continue
            for (override in guild.channelOverrides ?: continue) {
                if (override.flags and FAVORITED != 0) found.getOrPut(guildId) { HashSet() }.add(override.channelId)
            }
        }
        val channels = StoreStream.getChannels()
        for ((channelId, wanted) in pending) {
            val guildId = channels.getChannel(channelId)?.i() ?: continue
            if (guildId == 0L) continue
            if (wanted) found.getOrPut(guildId) { HashSet() }.add(channelId) else found[guildId]?.remove(channelId)
        }
        found.values.removeAll { it.isEmpty() }
        return found
    }

    /** Unpins [channelIds] of one server in a single request. [done] gets an error message, or null. */
    fun unpinAll(guildId: Long, channelIds: Collection<Long>, done: (String?) -> Unit) {
        val overrides = HashMap<Long, RestAPIParams.UserGuildSettings.ChannelOverride>()
        for (channelId in channelIds) {
            overrides[channelId] = RestAPIParams.UserGuildSettings.ChannelOverride(null, flags(guildId, channelId) and FAVORITED.inv())
            pending[channelId] = false
        }
        refreshList()
        Utils.threadPool.execute {
            val body = RestAPIParams.UserGuildSettings(null, null, null, null, null, null, overrides, null)
            val (_, error) = RestAPI.getApi().updateUserGuildSettings(guildId, body).await()
            if (error != null) {
                channelIds.forEach { pending.remove(it) }
                logger.error("Couldn't unpin the channels of server $guildId", error)
                refreshList()
            }
            Utils.mainThread.post { done(error?.let { it.message ?: "unknown error" }) }
        }
    }

    // endregion

    // region refreshing

    /** The channel list on screen and the last model Discord gave it, before the fixes changed it. */
    private var shownList: java.lang.ref.WeakReference<WidgetChannelsList>? = null
    private var shownModel: WidgetChannelListModel? = null

    /**
     * Keeps the channel list's latest model as Discord made it (at the highest priority, so before the fixes reorder
     * it), for [refreshList]. Each fix that changes the list registers it; storing it twice is harmless.
     */
    fun watchList(patcher: com.github.yutaplug.fixes.FixPatcher) {
        patcher.patch(
            WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java),
            object : de.robv.android.xposed.XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args[0] === refreshing) return
                    shownList = java.lang.ref.WeakReference(param.thisObject as WidgetChannelsList)
                    shownModel = param.args[0] as WidgetChannelListModel
                }
            },
        )
    }

    /**
     * Colors the line Discord has under its Events row like the theme ([ThemeUi.faint]). Runs when a line's view is
     * made. Each fix that adds the line registers it; coloring it twice is harmless.
     */
    fun themeLines(patcher: com.github.yutaplug.fixes.FixPatcher) {
        patcher.patch(
            WidgetChannelsListAdapter::class.java.getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Integer.TYPE),
            com.aliucord.patcher.Hook { call ->
                if (call.args[1] != LINE_TYPE) return@Hook
                val line = (call.result as? androidx.recyclerview.widget.RecyclerView.ViewHolder)?.itemView ?: return@Hook
                line.setBackgroundColor(ThemeUi.faint(line.context))
            },
        )
    }

    /** The row type of `ChannelListItemEventsSeparator`. */
    const val LINE_TYPE = 14

    /** The model being shown again by [refreshList] (not a new one from Discord). */
    @Volatile private var refreshing: WidgetChannelListModel? = null

    /**
     * Shows the channel list again, so a pin or favorite shows right away: Discord doesn't rebuild the list when only
     * a channel's FAVORITED flag changes, and its rows look unchanged, so they aren't redrawn either. Without
     * [redraw], only the rows that changed are drawn again.
     */
    fun refreshList(redraw: Boolean = true) {
        Utils.mainThread.post {
            val list = shownList?.get() ?: return@post
            val model = shownModel ?: return@post
            if (!list.isAdded || list.view == null) return@post
            try {
                refreshing = model
                WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java)
                    .apply { isAccessible = true }
                    .invoke(list, model)
                if (!redraw) return@post
                val adapter = WidgetChannelsList::class.java.getDeclaredField("adapter").apply { isAccessible = true }.get(list)
                (adapter as? androidx.recyclerview.widget.RecyclerView.Adapter<*>)?.notifyDataSetChanged()
            } catch (e: Throwable) {
                logger.error("Couldn't refresh the channel list", e)
            } finally {
                refreshing = null
            }
        }
    }

    // endregion

    /** [model] with other list items. */
    fun withItems(model: WidgetChannelListModel, items: List<ChannelListItem>): WidgetChannelListModel = model.copy(
        model.selectedGuild,
        items,
        model.isGuildSelected,
        model.showPremiumGuildHint,
        model.showEmptyState,
        model.guildScheduledEvents,
    )
}
