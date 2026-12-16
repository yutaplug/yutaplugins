package com.github.yutaplug.fixes.modernlist

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.guild.GuildFeature
import com.discord.models.guild.Guild
import com.discord.stores.StoreStream
import com.discord.utilities.font.FontUtils
import com.discord.utilities.premium.GuildBoostUtils
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemEventsSeparator
import com.discord.widgets.channels.list.items.ChannelListItemInvite
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ServerDetailsLoader
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.channellist.FavoritesServer
import com.github.yutaplug.fixes.onboarding.PickRow
import com.google.android.material.appbar.AppBarLayout
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Newer Discord's channel list: the server's name is under its banner instead of on it, with the members, Search and
 * invite buttons and the boost bar ([ServerHeaderRow], the list's first row), and category names are written as they
 * are, with their arrow after them. Discord's own header stays, only its name and shade are made see-through, so its
 * taps and what other fixes do with it keep working.
 */
internal class ModernListFix :
    Fix(
        "ModernChannelList",
        "Modern channel list",
        "Servers' channel lists look like newer Discord's: the server's name under its banner with the member count, " +
            "Search and invite buttons and the boost bar, and category names without capitals.",
    ) {
    private val headerId by lazy { Utils.getResId("channels_list_header", "id") }
    private val shadeId by lazy { Utils.getResId("channels_list_banner_foreground", "id") }
    private val collapsingId by lazy { Utils.getResId("collapsing_toolbar", "id") }
    private val listId by lazy { Utils.getResId("channels_list", "id") }
    private val categoryNameId by lazy { Utils.getResId("channels_item_category_name", "id") }
    private val categoryArrowId by lazy { Utils.getResId("channels_item_category_arrow", "id") }
    private val semiboldId by lazy { Utils.getResId("font_primary_semibold", "attr") }

    /** The name bar of each list. Weak: it holds its list, which keeps it alive as its scroll listener. */
    private val bars = WeakHashMap<RecyclerView, WeakReference<PinnedName>>()

    override fun start(context: Context) {
        current = this
        patchRowHolder()
        ChannelListParts.watchList(patcher)
        val configure = WidgetChannelsList::class.java.getDeclaredMethod("configureUI", WidgetChannelListModel::class.java)
        // After the other fixes that change the list (default priority), to stay above their rows.
        patcher.patch(
            configure,
            object : XC_MethodHook(PRIORITY_DEFAULT - 50) {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val model = param.args[0] as WidgetChannelListModel
                    val guild = model.selectedGuild ?: return
                    if (!hasHeader(model)) return
                    try {
                        param.args[0] = withHeader(model, guild)
                    } catch (e: Throwable) {
                        logger.error("Couldn't add the server's header", e)
                    }
                }
            },
        )
        patcher.patch(
            configure,
            Hook { call ->
                try {
                    arrange((call.thisObject as WidgetChannelsList).view ?: return@Hook, call.args[0] as WidgetChannelListModel)
                } catch (e: Throwable) {
                    logger.error("Couldn't arrange the channel list", e)
                }
            },
        )
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelCategory::class.java.getDeclaredMethod(
                "onConfigure",
                Int::class.javaPrimitiveType,
                ChannelListItem::class.java,
            ),
            Hook { call -> restyleCategory((call.thisObject as RecyclerView.ViewHolder).itemView) },
        )
        ChannelListParts.refreshList()
    }

    override fun stop(context: Context) {
        current = null
        for (list in ArrayList(bars.keys)) {
            bars[list]?.get()?.remove()
            list.rootView.findViewById<View>(headerId)?.alpha = 1f
            list.rootView.findViewById<View>(shadeId)?.alpha = 1f
            // Setting the adapter again makes every row anew, so categories get Discord's look back.
            list.adapter = list.adapter
        }
        bars.clear()
        ChannelListParts.refreshList()
    }

    /** See OnboardingFix: the list can ask for the row until it's drawn without it, so this stays once added. */
    private fun patchRowHolder() {
        if (rowPatched) return
        rowPatched = true
        patcher.api.patch(
            WidgetChannelsListAdapter::class.java.getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Integer.TYPE),
            PreHook { call ->
                if (call.args[1] == ServerHeaderItem.TYPE) call.result = ServerHeaderRow(call.thisObject as WidgetChannelsListAdapter)
            },
        )
    }

    /** Servers only: not DMs, student hubs, or the made-up Favorites server. */
    private fun hasHeader(model: WidgetChannelListModel): Boolean {
        val guild = model.selectedGuild ?: return false
        return model.isGuildSelected && guild.id != FavoritesServer.GUILD_ID && GuildFeature.HUB !in guild.features
    }

    private fun withHeader(model: WidgetChannelListModel, guild: Guild): WidgetChannelListModel {
        val items = ArrayList<ChannelListItem>(model.items.size + 1)
        var canInvite = false
        for (item in model.items) if (item is ChannelListItemInvite) canInvite = true else items.add(item)
        val details = ServerDetailsLoader.get(guild.id, id) { if (current === this) ChannelListParts.refreshList() }
        val boosts = guild.premiumSubscriptionCount
        // Servers with Discord's newer boosting have no levels, and what their goal is isn't known.
        val hasLevels = details != null && "TIERLESS_BOOSTING" !in details.features && guild.premiumTier < 3
        val goal = if (hasLevels) {
            GuildBoostUtils.INSTANCE.getBoostsRequiredForTier(
                guild.id,
                guild.premiumTier + 1,
                StoreStream.getExperiments(),
                StoreStream.getGuilds(),
            )
        } else {
            0
        }
        val header = ServerHeaderItem(
            guildId = guild.id,
            name = guild.name,
            badge = badgeOf(guild),
            members = StoreStream.getGuildMemberCounts().getApproximateMemberCount(guild.id),
            discoverable = GuildFeature.DISCOVERABLE in guild.features,
            canInvite = canInvite,
            showsBoosts = details?.showsBoostGoal == true,
            boosts = boosts,
            goal = goal,
            boostPercent = if (goal > 0) Math.min(100, boosts * 100 / goal) else 0,
            endsWithLine = items.firstOrNull() !is ChannelListItemEventsSeparator,
        )
        items.add(0, header)
        return ChannelListParts.withItems(model, items)
    }

    private fun badgeOf(guild: Guild): Int = when {
        GuildFeature.VERIFIED in guild.features -> Utils.getResId("ic_verified_badge", "drawable")
        GuildFeature.PARTNERED in guild.features -> Utils.getResId("ic_partnered_badge", "drawable")
        else -> 0
    }

    /** Discord's own header after it's set up: no name on the banner, and it scrolls away with the list. */
    private fun arrange(root: View, model: WidgetChannelListModel) {
        val list = root.findViewById<RecyclerView>(listId) ?: return
        val modern = hasHeader(model)
        val alpha = if (modern) 0f else 1f
        root.findViewById<View>(headerId)?.alpha = alpha
        root.findViewById<View>(shadeId)?.alpha = alpha
        if (modern) {
            val collapsing = root.findViewById<View>(collapsingId)
            if (model.selectedGuild?.banner == null) {
                collapsing?.visibility = View.GONE
            } else {
                (collapsing?.layoutParams as? AppBarLayout.LayoutParams)?.scrollFlags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL
            }
        }
        val bar = bars[list]?.get() ?: run {
            val container = list.parent as? CoordinatorLayout ?: return
            PinnedName(list, container).also {
                bars[list] = WeakReference(it)
                // Rows made before this was turned on are made again.
                list.adapter = list.adapter
            }
        }
        bar.setServer(if (modern) model.selectedGuild?.name else null)
    }

    /** Moves the arrow after the name and drops the capitals. Once per row: Discord only sets its text and colors. */
    private fun restyleCategory(view: View) {
        val row = view as? LinearLayout ?: return
        val name = row.findViewById<TextView>(categoryNameId) ?: return
        val params = name.layoutParams as? LinearLayout.LayoutParams ?: return
        if (params.weight == 0f) return
        val arrow = row.findViewById<ImageView>(categoryArrowId) ?: return
        val context = row.context
        row.removeView(arrow)
        params.width = ViewGroup.LayoutParams.WRAP_CONTENT
        params.weight = 0f
        params.marginStart = ThemeUi.dp(context, 16)
        params.marginEnd = ThemeUi.dp(context, 4)
        name.layoutParams = params
        // Leaves room for the server list beside it, the arrow, the voice icon and the add button.
        name.maxWidth = context.resources.displayMetrics.widthPixels - ThemeUi.dp(context, 230)
        name.isAllCaps = false
        name.textSize = 14f
        name.typeface = FontUtils.INSTANCE.getThemedFont(context, semiboldId)
        row.addView(arrow, row.indexOfChild(name) + 1)
        row.addView(Space(context), row.indexOfChild(arrow) + 1, LinearLayout.LayoutParams(0, 1, 1f))
    }

    companion object {
        @Volatile private var current: ModernListFix? = null
        private var rowPatched = false

        /** One of Fixes' own icons, in [color]. */
        fun icon(name: String, color: Int): Drawable? = PickRow.ownIcon(current?.resources, name, color)

        /** What tapping the server's name does in Discord: its header is still there and does it. */
        fun openServerSheet(adapter: RecyclerView.Adapter<*>) {
            val list = (adapter as? WidgetChannelsListAdapter)?.recycler ?: return
            list.rootView.findViewById<View>(Utils.getResId("channels_list_header", "id"))?.performClick()
        }

        /** What the list's Invite Members button does. By reflection: Kotlin can't call Discord's function classes. */
        fun invite(adapter: WidgetChannelsListAdapter, button: View) {
            try {
                val listener: Any = WidgetChannelsListAdapter::class.java.getDeclaredMethod("getOnSelectInvite").invoke(adapter) ?: return
                listener.javaClass.getMethod("invoke", Any::class.java).apply { isAccessible = true }.invoke(listener, button)
            } catch (e: Throwable) {
                current?.logger?.error("Couldn't open the invite", e)
            }
        }
    }
}
