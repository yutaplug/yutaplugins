package com.github.yutaplug.fixes.modernlist

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.guild.GuildFeature
import com.discord.models.guild.Guild
import com.discord.stores.StoreStream
import com.discord.utilities.font.FontUtils
import com.discord.widgets.channels.list.WidgetChannelListModel
import com.discord.widgets.channels.list.WidgetChannelsList
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemEventsSeparator
import com.discord.widgets.channels.list.items.ChannelListItemGuildScheduledEvents
import com.discord.widgets.channels.list.items.ChannelListItemInvite
import com.discord.widgets.guilds.invite.WidgetGuildInviteShare
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheet
import com.discord.widgets.guilds.profile.WidgetGuildProfileSheetViewModel
import com.discord.widgets.guildscheduledevent.WidgetGuildScheduledEventListBottomSheet
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ServerDetailsLoader
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.channellist.FavoritesServer
import com.github.yutaplug.fixes.onboarding.PickRow
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import de.robv.android.xposed.XC_MethodHook
import java.util.Collections
import java.util.WeakHashMap

/**
 * Newer Discord's channel list: the server's name is under its banner instead of on it, with the members and the Search
 * and invite buttons ([ServerHeader], in the list's app bar), the boost bar is the list's first row ([BoostRow]), and
 * category names are written as they are, with their arrow after them. Discord's own header stays, only its name and
 * shade are made see-through, so its taps and what other fixes do with it keep working.
 */
internal class ModernListFix :
    Fix(
        "ModernChannelList",
        "Modern channel list",
        "Servers' channel lists look like newer Discord's: the server's name under its banner with the member count, " +
            "Search and invite buttons and the boost bar, and category names without capitals. Each part can be turned " +
            "off, and the online count added.",
    ) {
    private val pinOption = FixOption(
        "modernListPinned",
        "Keep the header on top",
        "The server's name, members and buttons stay on top while you scroll. Off, they scroll away with the list.",
        true,
    )
    private val bannerOption = FixOption(
        "modernListOnBanner",
        "Name on the banner",
        "In servers with a banner, the name is on it, with the members and the Community label under it, so the header " +
            "takes less space. Other servers stay the same.",
        false,
    )
    private val compactOption = FixOption(
        "modernListCompact",
        "Compact",
        "A thinner boost bar, and smaller gaps around it, the server's name, the buttons and the Browse Channels and " +
            "Events rows.",
        false,
    )
    private val membersOption = FixOption("modernListMembers", "Member count", "How many members the server has, under its name.", true)
    private val onlineOption = FixOption(
        "modernListOnline",
        "Online count",
        "How many members are online, under the server's name. Updated every few minutes. With the member count on " +
            "too, it takes the place of the word Community or Discoverable.",
        false,
    )
    private val onlineLastOption = FixOption(
        "modernListOnlineLast",
        "Online count after members",
        "The online count comes after the member count instead of before it. For when both are on.",
        false,
    )
    private val searchOption = FixOption("modernListSearch", "Search button", "Searches the server's messages.", true)
    private val inviteOption = FixOption(
        "modernListInvite",
        "Invite button",
        "A small button next to Search. Off, Discord's own Invite Members button is in the list.",
        true,
    )
    private val eventsOption = FixOption(
        "modernListEvents",
        "Events as a button",
        "A small button at the top, with the number of events. Turn it off to have Events as a row in the list again.",
        true,
    )
    private val eventCountOption = FixOption(
        "modernListEventCount",
        "Event count next to the text",
        "The Events row says \"2 Events\", instead of having the number in a circle at its end. For when Events as a " +
            "button is off.",
        true,
    )
    private val kindOption = FixOption(
        "modernListKind",
        "Community label",
        "The word Community or Discoverable after the member count.",
        true,
    )
    private val iconOption = FixOption(
        "modernListIcon",
        "Community icon",
        "A house (Community, pink in boosted servers) or globe (Discoverable) after the server's name. Without Newer " +
            "icons, boosted servers have Discord's old boost level badge. Verified and partnered servers keep their own.",
        true,
    )
    private val sheetOption = FixOption(
        "modernListSheet",
        "Community in the server sheet",
        "The same icon and label in the sheet that opens when you tap the server's name.",
        true,
    )
    private val boostOption = FixOption("modernListBoosts", "Boost bar", "The server's boosts, in servers that show them.", true)
    private val categoryOption = FixOption(
        "modernListCategories",
        "New category names",
        "Category names without capitals, with the arrow after them.",
        true,
    )

    override val fixOptions
        get() = listOf(
            pinOption,
            bannerOption,
            compactOption,
            membersOption,
            onlineOption,
            onlineLastOption,
            kindOption,
            iconOption,
            sheetOption,
            searchOption,
            inviteOption,
            eventsOption,
            eventCountOption,
            boostOption,
            categoryOption,
        )

    private val headerId by lazy { Utils.getResId("channels_list_header", "id") }
    private val shadeId by lazy { Utils.getResId("channels_list_banner_foreground", "id") }
    private val collapsingId by lazy { Utils.getResId("collapsing_toolbar", "id") }
    private val toolbarId by lazy { Utils.getResId("channels_toolbar", "id") }
    private val listId by lazy { Utils.getResId("channels_list", "id") }
    private val categoryNameId by lazy { Utils.getResId("channels_item_category_name", "id") }
    private val categoryArrowId by lazy { Utils.getResId("channels_item_category_arrow", "id") }
    private val categoryAddId by lazy { Utils.getResId("channels_item_category_add", "id") }
    private val semiboldId by lazy { Utils.getResId("font_primary_semibold", "attr") }
    private val eventsLabelId by lazy { Utils.getResId("channels_list_item_guild_scheduled_event_label", "id") }
    private val eventsCountId by lazy { Utils.getResId("channels_list_item_guild_scheduled_event_count", "id") }

    private val appBarId by lazy { Utils.getResId("app_bar_layout", "id") }
    private val bannerId by lazy { Utils.getResId("channels_list_banner", "id") }

    /** The headers added to channel lists. */
    private val headers = WeakHashMap<ServerHeader, Boolean>()

    /** Whether Discord's list being shown has its invite button. Set just before the header is, on the main thread. */
    private var canInvite = false

    /** The events of its Events row, or -1 when it has none. Set with [canInvite]. */
    private var eventCount = -1

    private val counts by lazy { ServerCounts(logger) { if (current === this) ChannelListParts.refreshList() } }

    override fun start(context: Context) {
        current = this
        patchRowHolder()
        ChannelListParts.watchList(patcher)
        ChannelListParts.themeLines(patcher)
        patcher.patch(
            WidgetChannelsListAdapter::class.java.getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Integer.TYPE),
            Hook { call ->
                val row = call.result as? RecyclerView.ViewHolder ?: return@Hook
                if (call.args[1] == ChannelListParts.LINE_TYPE) {
                    alignLine(row.itemView)
                } else if (row is WidgetChannelsListAdapter.ItemGuildScheduledEvents) {
                    padRow(row.itemView)
                }
            },
        )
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
                        param.args[0] = withBoosts(model, guild)
                    } catch (e: Throwable) {
                        logger.error("Couldn't add the boost bar", e)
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
        if (isOptionOn(sheetOption)) {
            patcher.patch(
                WidgetGuildProfileSheet::class.java
                    .getDeclaredMethod("configureUI", WidgetGuildProfileSheetViewModel.ViewState.Loaded::class.java),
                Hook { call ->
                    try {
                        val sheet = (call.thisObject as WidgetGuildProfileSheet).view ?: return@Hook
                        SheetKind.show(sheet, call.args[0] as WidgetGuildProfileSheetViewModel.ViewState.Loaded)
                    } catch (e: Throwable) {
                        logger.error("Couldn't show the server's kind in its sheet", e)
                    }
                },
            )
        }
        if (!isOptionOn(eventsOption) && isOptionOn(eventCountOption)) {
            patcher.patch(
                WidgetChannelsListAdapter.ItemGuildScheduledEvents::class.java.getDeclaredMethod(
                    "onConfigure",
                    Int::class.javaPrimitiveType,
                    ChannelListItem::class.java,
                ),
                Hook { call ->
                    val item = call.args[1] as? ChannelListItemGuildScheduledEvents ?: return@Hook
                    countInText((call.thisObject as RecyclerView.ViewHolder).itemView, item.data.size)
                },
            )
        }
        if (isOptionOn(categoryOption)) {
            patcher.patch(
                WidgetChannelsListAdapter.ItemChannelCategory::class.java.getDeclaredMethod(
                    "onConfigure",
                    Int::class.javaPrimitiveType,
                    ChannelListItem::class.java,
                ),
                Hook { call -> restyleCategory((call.thisObject as RecyclerView.ViewHolder).itemView) },
            )
        }
        ChannelListParts.refreshList()
    }

    override fun stop(context: Context) {
        current = null
        for (header in ArrayList(headers.keys)) {
            val appBar = header.parent as? AppBarLayout ?: continue
            showDiscords(appBar, header)
            appBar.removeView(header)
            // Setting the adapter again makes every row anew, so they get Discord's look back.
            rowsOf(appBar)?.let { it.adapter = it.adapter }
        }
        headers.clear()
        ChannelListParts.refreshList()
    }

    /** See OnboardingFix: the list can ask for the row until it's drawn without it, so this stays once added. */
    private fun patchRowHolder() {
        if (rowPatched) return
        rowPatched = true
        patcher.api.patch(
            WidgetChannelsListAdapter::class.java.getDeclaredMethod("onCreateViewHolder", ViewGroup::class.java, Integer.TYPE),
            PreHook { call ->
                if (call.args[1] == BoostItem.TYPE) call.result = BoostRow(call.thisObject as WidgetChannelsListAdapter)
            },
        )
    }

    /** Servers only: not DMs, student hubs, or the made-up Favorites server. */
    private fun hasHeader(model: WidgetChannelListModel): Boolean {
        val guild = model.selectedGuild ?: return false
        return model.isGuildSelected && guild.id != FavoritesServer.GUILD_ID && GuildFeature.HUB !in guild.features
    }

    /** The list with the boost bar on top, and without Discord's rows that the header has a button for. */
    private fun withBoosts(model: WidgetChannelListModel, guild: Guild): WidgetChannelListModel {
        val items = ArrayList<ChannelListItem>(model.items.size + 1)
        val ownInvite = isOptionOn(inviteOption)
        val ownEvents = isOptionOn(eventsOption)
        canInvite = false
        eventCount = -1
        for (item in model.items) {
            if (item is ChannelListItemInvite) {
                canInvite = true
                if (ownInvite) continue
            } else if (item is ChannelListItemGuildScheduledEvents) {
                eventCount = item.data.size
                if (ownEvents) continue
            }
            items.add(item)
        }
        val startsWithLine = items.firstOrNull() is ChannelListItemEventsSeparator
        val boosts = if (isOptionOn(boostOption)) boostsOf(guild, !startsWithLine) else null
        if (boosts != null) {
            items.add(0, boosts)
        } else if (startsWithLine) {
            // The header ends with a line already.
            items.removeAt(0)
        }
        return ChannelListParts.withItems(model, items)
    }

    /** Null for servers that don't show their boosts, and while that isn't known yet. */
    private fun boostsOf(guild: Guild, endsWithLine: Boolean): BoostItem? {
        val details = ServerDetailsLoader.get(guild.id, id) { if (current === this) ChannelListParts.refreshList() }
        if (details == null || !details.showsBoostGoal) return null
        return BoostItem(guild.id, guild.premiumSubscriptionCount, BoostGoal.of(details.features), endsWithLine)
    }

    private fun summaryOf(guild: Guild, canInvite: Boolean): ServerSummary {
        val kind = ServerKind.of(guild)
        val showMembers = isOptionOn(membersOption)
        val showOnline = isOptionOn(onlineOption)
        val current = if (showMembers || showOnline) counts.of(guild.id) else null
        val onlineNow = if (showOnline && current != null) current.online else 0
        val members = when {
            !showMembers -> 0
            current != null && current.members > 0 -> current.members
            // Until Discord answers: its own count in the app, which can be off.
            else -> StoreStream.getGuildMemberCounts().getApproximateMemberCount(guild.id)
        }
        val about = ArrayList<String>(2)
        if (onlineNow > 0) about.add(String.format("%,d Online", onlineNow))
        if (members > 0) about.add(if (members == 1) "1 Member" else String.format("%,d Members", members))
        if (about.size == 2 && isOptionOn(onlineLastOption)) Collections.reverse(about)
        // There's only room for two.
        if (kind != null && about.size < 2 && isOptionOn(kindOption)) about.add(kind.label)
        return ServerSummary(
            guildId = guild.id,
            name = guild.name,
            badge = badgeOf(guild),
            kindIcon = if (isOptionOn(iconOption)) kind else null,
            about = about.joinToString("  •  "),
            canSearch = isOptionOn(searchOption),
            canInvite = canInvite && isOptionOn(inviteOption),
            events = if (isOptionOn(eventsOption)) eventCount else -1,
            onBanner = isOnBanner(guild),
        )
    }

    private fun isOnBanner(guild: Guild) = guild.banner != null && isOptionOn(bannerOption)

    private fun badgeOf(guild: Guild): Int = when {
        GuildFeature.VERIFIED in guild.features -> Utils.getResId("ic_verified_badge", "drawable")
        GuildFeature.PARTNERED in guild.features -> Utils.getResId("ic_partnered_badge", "drawable")
        isOptionOn(iconOption) -> BoostBadge.of(guild)
        else -> 0
    }

    /** Discord's own header after it's set up: no name on the banner, which scrolls away, and [ServerHeader] under it. */
    private fun arrange(root: View, model: WidgetChannelListModel) {
        val appBar = root.findViewById<AppBarLayout>(appBarId) ?: return
        val guild = model.selectedGuild
        val existing = appBar.findViewWithTag<ServerHeader>(ServerHeader.TAG)
        if (guild == null || !hasHeader(model)) {
            if (existing != null && existing.visibility == View.VISIBLE) {
                existing.visibility = View.GONE
                showDiscords(appBar, existing)
            }
            return
        }
        val header = existing ?: addHeader(appBar) ?: return
        // The label goes with Discord's own look, so it's made again after that.
        val wasHidden = existing == null || header.visibility != View.VISIBLE
        header.visibility = View.VISIBLE
        val onBanner = isOnBanner(guild)
        // Discord's name is already on the banner, with its badge and menu icon.
        val discords = if (onBanner) 1f else 0f
        appBar.findViewById<View>(headerId)?.alpha = discords
        appBar.findViewById<View>(shadeId)?.alpha = discords
        val bannerArea = appBar.findViewById<CollapsingToolbarLayout>(collapsingId)
        if (bannerArea != null) {
            val params = bannerArea.layoutParams as AppBarLayout.LayoutParams
            val namePinned = onBanner && isOptionOn(pinOption)
            params.scrollFlags = if (namePinned) {
                AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED
            } else {
                AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL
            }
            // With only the name's part left, Discord gives it the theme's colors, so the banner behind it is covered.
            bannerArea.scrimVisibleHeightTrigger = if (namePinned) nameHeight(appBar) + 1 else 0
            // No height instead of hidden: the app bar counts a hidden view's old height as room to scroll.
            params.height = if (guild.banner == null) 0 else header.bannerAreaHeight
            bannerArea.layoutParams = params
            val openServer = View.OnClickListener { openServerSheet(header) }
            for (part in bannerParts(appBar)) part.setOnClickListener(openServer)
        }
        appBar.findViewById<ImageView>(bannerId)?.let { banner ->
            val height = ThemeUi.dp(banner.context, BANNER_DP)
            if (banner.maxHeight != height) banner.maxHeight = height
            val params = banner.layoutParams as ViewGroup.MarginLayoutParams
            // The room above the buttons. Here and not in the header, so it scrolls away with the banner: under the name
            // alone it was a gap.
            val room = if (onBanner) ThemeUi.dp(banner.context, spacing().underBanner) else 0
            if (params.bottomMargin != room) {
                params.bottomMargin = room
                banner.layoutParams = params
            }
        }
        val otherServer = header.shown?.guildId != guild.id
        val summary = summaryOf(guild, canInvite)
        val changed = wasHidden || summary != header.shown
        // Before the label, so the last server's name can't stay if that fails.
        header.show(summary)
        if (changed) {
            appBar.findViewById<View>(bannerId)?.let { banner ->
                val kind = if (isOptionOn(iconOption)) ServerKind.of(guild) else null
                BannerLabel.show(banner, if (onBanner) summary.about else "", kind)
            }
        }
        // Discord does this itself for servers with a banner.
        if (otherServer && guild.banner == null) appBar.setExpanded(true, false)
    }

    /** What gets the taps on the banner. The toolbar over its top keeps those next to Discord's name for itself. */
    private fun bannerParts(appBar: View): List<View> =
        listOfNotNull(appBar.findViewById(collapsingId), appBar.findViewById(toolbarId))

    /** How high the part of the banner with Discord's name is. */
    private fun nameHeight(appBar: View): Int {
        val toolbar = appBar.findViewById<View>(toolbarId) ?: return 0
        return if (toolbar.height > 0) toolbar.height else toolbar.layoutParams.height
    }

    private fun addHeader(appBar: AppBarLayout): ServerHeader? {
        val bannerArea = appBar.findViewById<View>(collapsingId) ?: return null
        val header = ServerHeader(appBar.context)
        header.bannerAreaHeight = bannerArea.layoutParams.height
        header.bannerMaxHeight = appBar.findViewById<ImageView>(bannerId)?.maxHeight ?: 0
        val params = AppBarLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        // Without it, the header stops at the top once the banner has scrolled away.
        params.scrollFlags = if (isOptionOn(pinOption)) 0 else AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL
        appBar.addView(header, appBar.indexOfChild(bannerArea) + 1, params)
        headers[header] = true
        // Rows made before this was turned on are made again.
        rowsOf(appBar)?.let { it.adapter = it.adapter }
        return header
    }

    /** Gives Discord's header its own look back. Its scrolling and the banner's margin are set by Discord each time. */
    private fun showDiscords(appBar: AppBarLayout, header: ServerHeader) {
        appBar.findViewById<View>(headerId)?.alpha = 1f
        appBar.findViewById<View>(shadeId)?.alpha = 1f
        for (part in bannerParts(appBar)) {
            part.setOnClickListener(null)
            part.isClickable = false
        }
        appBar.findViewById<View>(bannerId)?.let { BannerLabel.remove(it) }
        appBar.findViewById<CollapsingToolbarLayout>(collapsingId)?.let { area ->
            area.scrimVisibleHeightTrigger = 0
            area.layoutParams = area.layoutParams.apply { height = header.bannerAreaHeight }
        }
        if (header.bannerMaxHeight > 0) appBar.findViewById<ImageView>(bannerId)?.maxHeight = header.bannerMaxHeight
    }

    private fun rowsOf(appBar: View): RecyclerView? = (appBar.parent as? View)?.findViewById(listId)

    /**
     * The line under the Events or Channels & Roles row: as wide as the header's, and halfway between that row's text and
     * the first channel's (12dp each side: the row above ends in 8dp of padding and a 4dp margin, the channel below
     * starts with 8dp of padding). With Compact on, it's 9dp above and 10dp below.
     */
    private fun alignLine(line: View) {
        val params = line.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val side = ThemeUi.dp(line.context, 16)
        params.setMargins(side, 0, side, ThemeUi.dp(line.context, spacing().underLine))
        line.layoutParams = params
    }

    /** "2 Events" on Discord's Events row, like newer Discord, in place of the number in a circle at its end. */
    private fun countInText(row: View, count: Int) {
        val label = row.findViewById<TextView>(eventsLabelId) ?: return
        row.findViewById<View>(eventsCountId)?.visibility = View.GONE
        val resources = row.resources
        label.text = if (count > 0) {
            // Discord's own text, so it's translated. Its other one for this leaves the number out in some languages.
            resources.getQuantityString(Utils.getResId("guild_events_plural_number", "plurals"), count)
                .replace("{#}", count.toString())
        } else {
            resources.getString(Utils.getResId("guild_events", "string"))
        }
    }

    /** Moves the arrow after the name and drops the capitals. Once per row: Discord only sets its text and colors. */
    private fun restyleCategory(view: View) {
        val row = view as? LinearLayout ?: return
        val name = row.findViewById<TextView>(categoryNameId) ?: return
        if (name.parent !== row) return
        val params = name.layoutParams as? LinearLayout.LayoutParams ?: return
        val arrow = row.findViewById<ImageView>(categoryArrowId) ?: return
        val context = row.context
        params.width = ViewGroup.LayoutParams.WRAP_CONTENT
        // In a group that's only as wide as what's in it, this doesn't stretch the name: it just makes the name what
        // gets shorter when there's no room for everything.
        params.weight = 1f
        params.marginStart = ThemeUi.dp(context, 16)
        params.marginEnd = ThemeUi.dp(context, 4)
        name.isAllCaps = false
        name.textSize = 14f
        name.typeface = FontUtils.INSTANCE.getThemedFont(context, semiboldId)

        val group = LinearLayout(context)
        group.gravity = Gravity.CENTER_VERTICAL
        group.isBaselineAligned = false
        // Discord has just started turning a collapsed category's arrow. Android keeps drawing a removed view until its
        // animation ends, which the row never hears about once the arrow is in the group: it showed a second arrow.
        arrow.clearAnimation()
        row.removeView(arrow)
        // With the voice icon, when Fully collapse categories has added it already.
        val after = row.indexOfChild(name) + 1
        val icon = row.getChildAt(after)?.takeIf { it.id != categoryAddId }
        row.removeView(name)
        group.addView(name, params)
        if (icon != null) {
            row.removeView(icon)
            group.addView(icon)
        }
        group.addView(arrow)
        val room = FrameLayout(context)
        room.addView(
            group,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL,
            ),
        )
        val place = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        place.marginEnd = ThemeUi.dp(context, 8)
        row.addView(room, 0, place)
    }

    companion object {
        @Volatile private var current: ModernListFix? = null
        private var rowPatched = false

        fun hasNewIcons(): Boolean = current?.plugin?.hasNewIcons() ?: true

        /** Changing Compact restarts the fix, which makes the header and every row again. */
        fun spacing(): ListSpacing {
            val fix = current ?: return ListSpacing.NORMAL
            return if (fix.isOptionOn(fix.compactOption)) ListSpacing.COMPACT else ListSpacing.NORMAL
        }

        /** Makes a Browse Channels or Events row less high with Compact on. For rows just made. */
        fun padRow(row: View) {
            val spacing = spacing()
            if (spacing == ListSpacing.NORMAL) return
            val padding = ThemeUi.dp(row.context, spacing.rowPadding)
            row.setPadding(row.paddingLeft, padding, row.paddingRight, padding)
        }

        /** One of Fixes' own icons, in [color], or in its own colors without one. */
        fun icon(name: String, color: Int?): Drawable? = PickRow.ownIcon(current?.resources, name, color)

        /** The same, but with Newer icons off, Discord's old icon for the same thing, [discords]. */
        fun matchingIcon(context: Context, name: String, discords: String, color: Int): Drawable? =
            if (hasNewIcons()) icon(name, color) else PickRow.discordIcon(context, discords, color)

        /** Newer Discord's banner height. 126.21's is 150. */
        private const val BANNER_DP = 130

        /** What tapping the server's name does in Discord: its header is still there and does it. */
        fun openServerSheet(header: ServerHeader) {
            (header.parent as? View)?.findViewById<View>(Utils.getResId("channels_list_header", "id"))?.performClick()
        }

        /** What tapping the list's Invite Members button does: opens Discord's invite menu. */
        fun openInvite(button: View, guildId: Long) {
            try {
                val manager = managerNear(button) ?: return
                (WidgetGuildInviteShare::class.java.getField("Companion").get(null) as WidgetGuildInviteShare.Companion)
                    .launch(button.context, manager, guildId, null, false, null, null, "Directory")
            } catch (e: Throwable) {
                current?.logger?.error("Couldn't open the invite menu", e)
            }
        }

        /** What tapping the list's Events row does: opens the server's events. */
        fun openEvents(button: View, guildId: Long) {
            try {
                val manager = managerNear(button) ?: return
                val sheet = WidgetGuildScheduledEventListBottomSheet::class.java.getField("Companion").get(null)
                (sheet as WidgetGuildScheduledEventListBottomSheet.Companion).show(manager, guildId, null)
            } catch (e: Throwable) {
                current?.logger?.error("Couldn't open the events", e)
            }
        }

        private fun managerNear(button: View): FragmentManager? {
            val adapter = adapterNear(button) ?: return null
            val field = WidgetChannelsListAdapter::class.java.getDeclaredField("fragmentManager").apply { isAccessible = true }
            return field.get(adapter) as? FragmentManager
        }

        private fun adapterNear(button: View): WidgetChannelsListAdapter? =
            button.rootView.findViewById<RecyclerView>(Utils.getResId("channels_list", "id"))?.adapter as? WidgetChannelsListAdapter

        /** What holding it does: copies an invite link. By reflection: Kotlin can't call Discord's function classes. */
        fun copyInvite(button: View) {
            try {
                val adapter = adapterNear(button) ?: return
                val listener: Any = WidgetChannelsListAdapter::class.java.getDeclaredMethod("getOnSelectInvite").invoke(adapter) ?: return
                listener.javaClass.getMethod("invoke", Any::class.java).apply { isAccessible = true }.invoke(listener, button)
            } catch (e: Throwable) {
                current?.logger?.error("Couldn't copy an invite", e)
            }
        }
    }
}
