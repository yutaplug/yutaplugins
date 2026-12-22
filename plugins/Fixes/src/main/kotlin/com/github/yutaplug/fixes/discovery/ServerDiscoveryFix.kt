package com.github.yutaplug.fixes.discovery

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.guild.welcome.GuildWelcomeScreen
import com.discord.stores.StoreGuildWelcomeScreens
import com.discord.stores.StoreStream
import com.discord.widgets.guilds.list.GuildListItem
import com.discord.widgets.guilds.list.GuildListViewHolder
import com.discord.widgets.guilds.list.WidgetGuildListAdapter
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook

/**
 * Server Discovery, from newer Discord: a Discover button (a compass) under Add a Server in the server list opens
 * [DiscoveryPage].
 *
 * The button is one of Discord's own list items with an id of its own: an `UnavailableItem` (Discord's view model does
 * nothing when one is tapped), given its own view type so it's drawn as a copy of the Add a Server circle.
 */
internal class ServerDiscoveryFix :
    Fix(
        "ServerDiscovery",
        "Server discovery",
        "Adds a Discover button under Add a Server in the server list: browse featured servers and the app directory " +
            "by category, search them, preview and join servers, and add apps, like newer Discord.",
    ) {
    /** The Discover button's list item (made once: the list compares items by id). */
    private val button: GuildListItem by lazy {
        GuildListItem.UnavailableItem(0).also { item ->
            GuildListItem::class.java.getDeclaredField("itemId").apply { isAccessible = true }.setLong(item, ITEM_ID)
        }
    }

    override fun start(context: Context) {
        patchWelcomeScreen()
        val adapter = WidgetGuildListAdapter::class.java

        // Put the button after Add a Server (or before the bottom space when that's missing). At the highest priority,
        // so before other plugins' hooks: HideServers remembers the list by position, and when it ran first (the order
        // is random at the same priority) it drew its toggle's eye on this button.
        patcher.patch(
            adapter.getDeclaredMethod("setItems", List::class.java, java.lang.Boolean.TYPE),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    try {
                        @Suppress("UNCHECKED_CAST")
                        val items = param.args[0] as List<GuildListItem>
                        if (items.any { it.itemId == ITEM_ID }) return
                        val withButton = ArrayList(items)
                        val create = withButton.indexOfFirst { it === GuildListItem.CreateItem.INSTANCE }
                        val space = withButton.indexOfFirst { it === GuildListItem.SpaceItem.INSTANCE }
                        val at = when {
                            create >= 0 -> create + 1
                            space >= 0 -> space
                            else -> withButton.size
                        }
                        withButton.add(at, button)
                        param.args[0] = withButton
                    } catch (e: Throwable) {
                        logger.error("Couldn't add Discover to the server list", e)
                    }
                }
            },
        )

        patcher.patch(
            adapter.getDeclaredMethod("getItemViewType", Integer.TYPE),
            Hook { call ->
                val list = call.thisObject as WidgetGuildListAdapter
                if (list.getItemId(call.args[0] as Int) == ITEM_ID) call.result = VIEW_TYPE
            },
        )

        patcher.patch(
            adapter.getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Integer.TYPE),
            PreHook { call ->
                if (call.args[1] != VIEW_TYPE) return@PreHook
                try {
                    call.result = GuildListViewHolder.SimpleViewHolder(buttonView(call.args[0] as ViewGroup))
                } catch (e: Throwable) {
                    logger.error("Couldn't draw Discover in the server list", e)
                }
            },
        )

        // Discord sets the row's click to its own handler (which does nothing for this item): it opens Discovery.
        patcher.patch(
            adapter.getDeclaredMethod("onBindViewHolder", GuildListViewHolder::class.java, Integer.TYPE),
            Hook { call ->
                val list = call.thisObject as WidgetGuildListAdapter
                if (list.getItemId(call.args[1] as Int) != ITEM_ID) return@Hook
                val holder = call.args[0] as GuildListViewHolder
                holder.itemView.setOnClickListener { view -> Utils.openPageWithProxy(view.context, DiscoveryPage()) }
            },
        )
    }

    /**
     * Previewing a server (tapping it in Discovery) stores the welcome screen from Discord's join answer, which no longer
     * has one: 126.21 then marked it loaded with nothing in it, opened the welcome sheet for it anyway, and the sheet
     * stayed empty under "Top things to do here". Without one in the answer, the real one is asked for instead; a
     * server without a welcome screen answers 404, and then no sheet opens.
     */
    private fun patchWelcomeScreen() {
        val skipEmpty = PreHook { call ->
            if (call.args[1] != null) return@PreHook
            call.result = null
            try {
                StoreStream.getGuildWelcomeScreens().fetchIfNonexisting(call.args[0] as Long)
            } catch (e: Throwable) {
                logger.warn("Couldn't load the welcome screen: $e")
            }
        }
        // The store's method is tiny, so ART can copy it into StoreStream's, which calls it: both are hooked.
        patcher.patch(
            StoreGuildWelcomeScreens::class.java.getDeclaredMethod("handleGuildJoined", java.lang.Long.TYPE, GuildWelcomeScreen::class.java),
            skipEmpty,
        )
        patcher.patch(
            StoreStream::class.java.getDeclaredMethod("handleGuildJoined", java.lang.Long.TYPE, GuildWelcomeScreen::class.java),
            skipEmpty,
        )
    }

    override fun stop(context: Context) {}

    /** A copy of the Add a Server circle, with the compass in the same green. */
    private fun buttonView(parent: ViewGroup) =
        LayoutInflater.from(parent.context).inflate(Utils.getResId("widget_guilds_list_item_guild_new", "layout"), parent, false).also { view ->
            view.findViewById<ImageView>(Utils.getResId("guilds_item_profile_avatar", "id"))?.apply {
                val compass = Utils.getResId("ic_compass", "drawable")
                if (compass != 0) setImageResource(compass)
                contentDescription = "Explore Discoverable Servers"
            }
        }

    private companion object {
        /** Not any real item's id: servers and DMs are positive, Discord's own items small negative numbers. */
        const val ITEM_ID = -0x5D15C0L

        /** Not one of Discord's view types (0 to 9). */
        const val VIEW_TYPE = 0x5D15
    }
}
