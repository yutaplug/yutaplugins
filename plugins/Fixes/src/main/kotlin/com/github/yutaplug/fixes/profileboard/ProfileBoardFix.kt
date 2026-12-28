package com.github.yutaplug.fixes.profileboard

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.fragment.app.Fragment
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.facebook.drawee.generic.GenericDraweeHierarchy
import com.facebook.drawee.view.SimpleDraweeView
import com.google.android.flexbox.FlexboxLayout
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ProfileResponses
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.markdown.GameSheet
import com.github.yutaplug.fixes.onboarding.PickRow
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.regex.Pattern

/**
 * Newer Discord's profile board: the game widgets people put on their profile (a favorite game, games in rotation,
 * games they like and games they want to play), in a Board tab of the profile sheet.
 *
 * The widgets come with each profile response ([ProfileResponses], read by [Boards]); the games are only ids, so
 * their names and icons are looked up ([GameCatalog]). Each widget is drawn with the profile's own activity card
 * (`widget_user_rich_presence`: section header, card, large image and text lines): a card per game with its comment
 * and tags for the favorite game and games in rotation, and one card with a row of games for the two lists. The cards
 * take the sheet's own card color (About Me's), so they match the profile colors Profile effects paints.
 *
 * With the "Wishlists" option, a Wishlist tab shows the Shop items the person wishes for ([Wishlists]): their
 * pictures and names in a grid on the same kind of card. With "Recent activity", an Activity tab shows what they
 * played, watched and listened to lately ([RecentActivity]), a card each.
 *
 * The tabs ([ProfileTabs], in newer Discord's look or 126.21's) sit under the profile's buttons, each only when the
 * person has something for it. All but Main hide the sheet's other sections after the tabs and show their own; going
 * back to Main shows them again and has Discord configure the sheet once more, so every section is as Discord wants it.
 */
internal class ProfileBoardFix :
    Fix(
        ID,
        "Profile board and wishlist",
        "Adds Board, Activity and Wishlist tabs to profiles: the games people put there (their favorite game, games in " +
            "rotation, games they like and games they want to play), what they played lately and the Shop items they " +
            "wish for.",
    ) {
    private val activityOption = FixOption(
        "profileBoardActivity",
        "Recent activity",
        "An Activity tab with what people played, watched and listened to lately, when they share it.",
        true,
    )
    private val wishOption = FixOption(
        "profileBoardWishlist",
        "Wishlists",
        "A Wishlist tab with the Shop items people wish for, when they have any.",
        true,
    )

    private val modernOption = FixOption(MODERN_TABS, MODERN_TABS_TITLE, MODERN_TABS_ABOUT, true)

    override val fixOptions get() = listOf(activityOption, wishOption, modernOption)

    private var wishes = false
    private var activity = false

    private val onProfile = ProfileResponses.Listener { _, text ->
        Boards.take(text)
        if (wishes) Wishlists.take(text)
    }

    /** The sheets with a board part, to redraw them when a board or game arrives and to undo them on stop. */
    private val made = ArrayList<WeakReference<SheetBoard>>()

    /**
     * One sheet's tabs and what's in them, kept as the tabs row's tag. Holds views of its own sheet only; the
     * fragment and its last state (to configure the sheet again) weakly and by value.
     */
    private class SheetBoard(val tabs: ProfileTabs, val box: LinearLayout, val activityBox: LinearLayout, val wishBox: LinearLayout) {
        val tabsRow: View get() = tabs.view

        /** What's in the tabs, from [BOARD_TAB] on. */
        val boxes = arrayOf(box, activityBox, wishBox)
        var userId = 0L
        var drawn: Any? = null
        var gamesKnown = -1
        var activityDrawn: Any? = null
        var activityGamesKnown = -1
        var wishDrawn: Any? = null

        /** The open tab: [MAIN_TAB], [BOARD_TAB], [ACTIVITY_TAB] or [WISH_TAB]. */
        var open = MAIN_TAB
        val boardOpen get() = open != MAIN_TAB

        /** The profile card color the tabs are painted for ([ProfileTabs.paint]); null until known. */
        var tabColor: Int? = null

        /** The sections the Board tab hid, with the visibility they had. */
        val hidden = HashMap<View, Int>()

        var sheet: WeakReference<Fragment>? = null
        var lastState: WidgetUserSheetViewModel.ViewState? = null
    }

    private val configureUi: Method by lazy {
        WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java)
            .apply { isAccessible = true }
    }

    override fun start(context: Context) {
        wishes = isOptionOn(wishOption)
        activity = isOptionOn(activityOption)
        Boards.onBoard = { userId -> redraw { it == userId } }
        RecentActivity.onLoaded = { userId -> redraw { it == userId } }
        Wishlists.onLoaded = { userId -> redraw { it == userId } }
        GameCatalog.listen(id) { redraw { true } }
        AppWidgets.onLoaded = { redraw { true } }
        ProfileResponses.listen(patcher.api, onProfile)
        patcher.patch(
            WidgetUserSheet::class.java.getDeclaredMethod("configureUI", WidgetUserSheetViewModel.ViewState::class.java),
            Hook { call ->
                val state = call.args[0] as? WidgetUserSheetViewModel.ViewState.Loaded ?: return@Hook
                val fragment = call.thisObject as Fragment
                val root = fragment.view ?: return@Hook
                try {
                    val part = partIn(root) ?: return@Hook
                    part.sheet = WeakReference(fragment)
                    part.lastState = state
                    if (part.userId != state.user.id) {
                        if (part.boardOpen) closeBoard(part, reconfigure = false)
                        part.userId = state.user.id
                        part.drawn = null
                        part.activityDrawn = null
                        part.wishDrawn = null
                    }
                    draw(part)
                    // Discord just showed its sections again; the Board tab keeps them hidden.
                    if (part.boardOpen) hideSections(part)
                    matchCards(part)
                } catch (e: Throwable) {
                    logger.error("Couldn't show the profile board", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        ProfileResponses.forget(onProfile)
        for (ref in made) {
            val part = ref.get() ?: continue
            if (part.boardOpen) closeBoard(part, reconfigure = false)
            (part.tabsRow.parent as? ViewGroup)?.removeView(part.tabsRow)
            for (box in part.boxes) (box.parent as? ViewGroup)?.removeView(box)
        }
        made.clear()
        Boards.clear()
        RecentActivity.clear()
        Wishlists.clear()
        GameCatalog.stop(id)
        AppWidgets.clear()
    }

    private fun redraw(which: (Long) -> Boolean) {
        made.removeAll { it.get() == null }
        for (ref in made) {
            val part = ref.get() ?: continue
            if (!which(part.userId)) continue
            try {
                draw(part)
                matchCards(part)
            } catch (e: Throwable) {
                logger.error("Couldn't redraw the profile board", e)
            }
        }
    }

    /** The sheet's tabs and board, made once: under the profile's buttons. Null when Discord's tabs can't be made. */
    private fun partIn(root: View): SheetBoard? {
        val content = root.findViewById<LinearLayout>(Utils.getResId("user_sheet_content", "id")) ?: return null
        var i = 0
        while (i < content.childCount) {
            (content.getChildAt(i++).tag as? SheetBoard)?.let { return it }
        }
        val ctx = content.context
        val titles = listOf("Main", "Board", "Activity", "Wishlist")
        val tabs = (if (isOptionOn(modernOption)) LineTabs(ctx, titles) else BoxTabs.make(ctx, titles)) ?: return null
        fun box() = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val part = SheetBoard(tabs, box(), box(), box())
        val tabsRow = tabs.view
        tabsRow.visibility = View.GONE
        tabsRow.tag = part
        tabs.onPick = { tab -> if (tab == MAIN_TAB) closeBoard(part, reconfigure = true) else openTab(part, tab) }

        val buttons = content.findViewById<View>(Utils.getResId("user_sheet_profile_actions_container", "id"))
        val at = if (buttons != null && buttons.parent === content) content.indexOfChild(buttons) + 1 else Math.min(1, content.childCount)
        val wide = ViewGroup.LayoutParams.MATCH_PARENT
        val tall = ViewGroup.LayoutParams.WRAP_CONTENT
        content.addView(tabsRow, at, LinearLayout.LayoutParams(wide, tall))
        for ((i, box) in part.boxes.withIndex()) content.addView(box, at + 1 + i, LinearLayout.LayoutParams(wide, tall))
        made.removeAll { it.get() == null }
        made.add(WeakReference(part))
        return part
    }

    /** Shows one of the other tabs in place of the profile's sections. */
    private fun openTab(part: SheetBoard, tab: Int) {
        if (part.open == tab) return
        val fromMain = part.open == MAIN_TAB
        part.open = tab
        if (fromMain) hideSections(part)
        for ((i, box) in part.boxes.withIndex()) box.visibility = if (tab == BOARD_TAB + i) View.VISIBLE else View.GONE
        markTab(part)
    }

    private fun markTab(part: SheetBoard) {
        part.tabs.mark(part.open)
        part.tabColor?.let { part.tabs.paint(it) }
    }

    /** Back to the profile: its sections as they were, then configured again by Discord when [reconfigure]. */
    private fun closeBoard(part: SheetBoard, reconfigure: Boolean) {
        part.open = MAIN_TAB
        for (box in part.boxes) box.visibility = View.GONE
        for ((view, visibility) in part.hidden) view.visibility = visibility
        part.hidden.clear()
        markTab(part)
        if (!reconfigure) return
        val fragment = part.sheet?.get() ?: return
        val state = part.lastState ?: return
        try {
            configureUi.invoke(fragment, state)
        } catch (e: Throwable) {
            logger.error("Couldn't redraw the profile", e)
        }
    }

    /** Hides every section after the tabs (except the tabs' own), remembering what each was. */
    private fun hideSections(part: SheetBoard) {
        val content = part.tabsRow.parent as? ViewGroup ?: return
        var i = content.indexOfChild(part.tabsRow) + 1
        while (i < content.childCount) {
            val child = content.getChildAt(i++)
            if (child.visibility == View.GONE || part.boxes.any { it === child }) continue
            part.hidden[child] = child.visibility
            child.visibility = View.GONE
        }
    }

    private fun draw(part: SheetBoard) {
        val widgets = Boards.of(part.userId)
        val hasBoard = widgets != null && widgets.isNotEmpty()
        if (wishes) Wishlists.want(part.userId)
        val wishItems = if (wishes) Wishlists.of(part.userId) else null
        val hasWishes = wishItems != null && wishItems.isNotEmpty()
        if (activity && part.userId > 0) RecentActivity.want(part.userId)
        val recent = if (activity) RecentActivity.of(part.userId) else null
        val hasActivity = recent != null && recent.isNotEmpty()
        val has = booleanArrayOf(true, hasBoard, hasActivity, hasWishes)
        // A tab whose content went away; not configured again here: this can run inside Discord's own configureUI.
        if (!has[part.open]) closeBoard(part, reconfigure = false)
        for ((tab, shown) in has.withIndex()) part.tabs.show(tab, shown)
        part.tabsRow.visibility = if (hasBoard || hasActivity || hasWishes) View.VISIBLE else View.GONE
        drawActivity(part, recent ?: emptyList())
        if (part.wishDrawn !== wishItems) {
            part.wishDrawn = wishItems
            part.wishBox.removeAllViews()
            if (wishItems != null && wishItems.isNotEmpty()) addWishlist(part.wishBox, wishItems)
        }
        if (widgets == null || widgets.isEmpty()) {
            part.box.removeAllViews()
            part.drawn = widgets
            return
        }
        val ids = widgets.flatMap { widget -> widget.games.map { it.id } }
        val apps = widgets.filter { it.type == BoardKinds.APPLICATION }.map { it.appId }
        // App widgets' headers show the app's name and icon, from the same lookup as games.
        GameCatalog.want(ids + apps)
        if (apps.isNotEmpty()) AppWidgets.want(part.userId, apps)
        // configureUI runs often; only a new board or newly arrived games and app data need drawing again.
        val ready = (ids + apps).count { GameCatalog.get(it) != null } +
            apps.count { AppWidgets.hasConfig(it) } * 1000 +
            (if (apps.isNotEmpty() && AppWidgets.hasData(part.userId)) 1_000_000 else 0)
        if (part.drawn === widgets && part.gamesKnown == ready) return
        part.drawn = widgets
        part.gamesKnown = ready

        part.box.removeAllViews()
        for (widget in widgets) {
            when {
                widget.type == BoardKinds.APPLICATION -> addAppWidget(part.box, widget.appId, part.userId)
                BoardKinds.isDetailed(widget.type) -> addGameCards(part.box, widget)
                else -> addGameRow(part.box, widget)
            }
        }
    }

    /** What they did lately, a card each. Drawn again only for a new list or once more of its games are known. */
    private fun drawActivity(part: SheetBoard, entries: List<RecentEntry>) {
        val apps = entries.map { it.gameId }.filter { it != 0L }
        if (apps.isNotEmpty()) GameCatalog.want(apps)
        val ready = apps.count { GameCatalog.get(it) != null }
        if (part.activityDrawn === entries && part.activityGamesKnown == ready) return
        part.activityDrawn = entries
        part.activityGamesKnown = ready
        part.activityBox.removeAllViews()
        for (entry in entries) addRecent(part.activityBox, entry)
    }

    private fun addRecent(box: LinearLayout, entry: RecentEntry) {
        val card = ActivityCard.inflate(box)
        card.hideActivityParts()
        card.header.text = "Recent activity"
        card.header.isAllCaps = false
        card.header.visibility = if (box.childCount == 0) View.VISIBLE else View.GONE
        val info = GameCatalog.get(entry.gameId)
        // The square icon: these cards have no room for box art.
        showArt(card.image, entry.picture ?: info?.iconUrl ?: info?.coverUrl)
        card.title.text = entry.name ?: info?.name ?: "…"
        showLine(card.details, entry.subtitle)
        card.state.visibility = View.GONE
        card.time.visibility = View.GONE
        addNotes(card, entry.notes)
        if (entry.isGame) (card.image.parent?.parent as? View)?.let { makeOpenable(it, entry.gameId, ripple = true) }
        box.addView(card.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** An entry's notes under its name, two to a line, each after its icon. */
    private fun addNotes(card: ActivityCard, notes: List<RecentNote>) {
        val lines = card.state.parent as? ViewGroup ?: return
        val ctx = card.root.context
        val icons = ThemeUi.dp(ctx, 16)
        val gap = ThemeUi.dp(ctx, 4)
        var line: LinearLayout? = null
        for (note in notes) {
            val text = copyText(card.details, note.text, 1)
            text.gravity = Gravity.CENTER_VERTICAL
            text.compoundDrawablePadding = gap
            PickRow.ownIcon(resources, note.icon, card.details.currentTextColor)?.let {
                it.setBounds(0, 0, icons, icons)
                text.setCompoundDrawablesRelative(it, null, null, null)
            }
            val half = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            val started = line
            if (started != null && !note.wide) {
                started.addView(text, half)
                line = null
                continue
            }
            if (started != null) fillLine(started)
            val made = LinearLayout(ctx)
            made.addView(text, half)
            lines.addView(
                made,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = gap },
            )
            line = if (note.wide) null else made
        }
        line?.let { fillLine(it) }
    }

    /** A note alone on its line is still half as wide. */
    private fun fillLine(line: LinearLayout) = line.addView(View(line.context), LinearLayout.LayoutParams(0, 0, 1f))

    /**
     * Gives the tabs' cards the sheet's own card look (About Me's card, which Profile effects makes see-through
     * over the profile colors), whichever of the two drew last.
     */
    private fun matchCards(part: SheetBoard) {
        val content = part.tabsRow.parent as? ViewGroup ?: return
        val model = content.findViewById<CardView>(Utils.getResId("about_me_card", "id")) ?: return
        val color = model.cardBackgroundColor
        if (part.tabColor != color.defaultColor) {
            part.tabColor = color.defaultColor
            part.tabs.paint(color.defaultColor)
        }
        val elevation = model.cardElevation
        for (box in part.boxes) {
            var i = 0
            while (i < box.childCount) {
                val section = box.getChildAt(i++) as? ViewGroup ?: continue
                var j = 0
                while (j < section.childCount) {
                    val card = section.getChildAt(j++) as? CardView ?: continue
                    if (card.cardBackgroundColor.defaultColor != color.defaultColor) card.setCardBackgroundColor(color)
                    card.cardElevation = elevation
                }
            }
        }
    }

    /**
     * The wish list, like newer Discord's mobile app: how many items there are, and the items as picture tiles
     * ([WishTile]) in a grid, two to a row, right on the profile.
     */
    private fun addWishlist(box: LinearLayout, items: List<WishItem>) {
        val card = ActivityCard.inflate(box)
        val header = card.header
        header.text = if (items.size == 1) "1 Item" else "${items.size} Items"
        header.isAllCaps = false
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        val ctx = box.context
        (header.parent as ViewGroup).removeView(header)
        box.addView(header)
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val gap = ThemeUi.dp(ctx, 18)
        var row: LinearLayout? = null
        for ((index, item) in items.withIndex()) {
            if (index % WISH_COLUMNS == 0) {
                row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(
                    row,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (index > 0) topMargin = gap
                    },
                )
            }
            row!!.addView(
                WishTile(ctx, item, resources),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index % WISH_COLUMNS > 0) marginStart = gap
                },
            )
        }
        val last = row
        while (last != null && last.childCount < WISH_COLUMNS) {
            last.addView(View(ctx), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = gap })
        }
        box.addView(
            grid,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                val side = ThemeUi.dp(ctx, 16)
                setMargins(side, 0, side, side)
            },
        )
    }

    /** The profile's activity card layout, inflated for one widget section. */
    private class ActivityCard(val root: View) {
        val header: TextView = find("rich_presence_header")
        val image: SimpleDraweeView = find("rich_presence_image_large")
        val title: TextView = find("rich_presence_title")
        val details: TextView = find("rich_presence_details")
        val state: TextView = find("rich_presence_state")
        val time: TextView = find("rich_presence_time")

        private fun <T : View> find(name: String): T =
            root.findViewById(Utils.getResId(name, "id")) ?: throw IllegalStateException("No $name in the activity card")

        /** Hides what an activity has and a game doesn't: its small image and buttons. */
        fun hideActivityParts() {
            for (name in listOf("rich_presence_image_small", "rich_presence_primary_button", "rich_presence_secondary_button")) {
                root.findViewById<View>(Utils.getResId(name, "id"))?.visibility = View.GONE
            }
        }

        companion object {
            fun inflate(parent: ViewGroup): ActivityCard {
                val layout = Utils.getResId("widget_user_rich_presence", "layout")
                return ActivityCard(LayoutInflater.from(parent.context).inflate(layout, parent, false))
            }
        }
    }

    /** The favorite game and games in rotation: a card per game, the section's title on the first. */
    private fun addGameCards(box: LinearLayout, widget: BoardWidget) {
        var first = true
        for (game in widget.games) {
            val card = ActivityCard.inflate(box)
            card.hideActivityParts()
            card.header.text = BoardKinds.title(widget.type)
            card.header.visibility = if (first) View.VISIBLE else View.GONE
            first = false

            val info = GameCatalog.get(game.id)
            // Box art is portrait, like newer Discord's; a game with only its square icon keeps it square, so
            // nothing of it is cut off.
            val portrait = info?.coverUrl != null
            card.image.layoutParams = card.image.layoutParams.apply {
                width = ThemeUi.dp(box.context, if (portrait) COVER_WIDE else ICON_SIZE)
                height = ThemeUi.dp(box.context, if (portrait) COVER_TALL else ICON_SIZE)
            }
            showArt(card.image, info?.art)
            card.title.text = info?.name ?: "…"
            // In quotes, as Discord shows a game's comment.
            showLine(card.details, game.comment?.let { "“$it”" })
            card.state.visibility = View.GONE
            if (game.tags.isNotEmpty()) addTagChips(card, game.tags.map { BoardKinds.tag(it) })
            card.time.visibility = View.GONE
            // The whole card opens the game's profile, like newer Discord.
            (card.image.parent?.parent as? View)?.let { makeOpenable(it, game.id, ripple = true) }
            box.addView(card.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    /**
     * A game's tags as chips under its name, wrapping onto more lines: the profile's own role chips
     * (`guild_role_chip`, without the role's dot and icon). The first [MAX_TAGS], then "+N" for the rest, as
     * newer Discord does.
     */
    private fun addTagChips(card: ActivityCard, tags: List<String>) {
        val lines = card.state.parent as? ViewGroup ?: return
        val ctx = card.root.context
        val chips = FlexboxLayout(ctx, null).apply {
            flexDirection = 0
            flexWrap = 1
        }
        val shown = if (tags.size > MAX_TAGS) tags.subList(0, MAX_TAGS) + "+${tags.size - MAX_TAGS}" else tags
        val chipLayout = Utils.getResId("guild_role_chip", "layout")
        val gap = ThemeUi.dp(ctx, 4)
        for (tag in shown) {
            val chip = LayoutInflater.from(ctx).inflate(chipLayout, chips, false)
            chip.findViewById<View>(Utils.getResId("role_chip_dot", "id"))?.visibility = View.GONE
            chip.findViewById<View>(Utils.getResId("role_chip_icon", "id"))?.visibility = View.GONE
            chip.findViewById<TextView>(Utils.getResId("role_chip_text", "id"))?.text = tag
            chips.addView(
                chip,
                FlexboxLayout.LayoutParams(ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)).apply {
                    marginEnd = gap
                    topMargin = gap
                },
            )
        }
        lines.addView(
            chips,
            lines.indexOfChild(card.state),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = gap
            },
        )
    }

    /**
     * Games I like and want to play: one card with the games' box art in a grid, three to a row, like newer Discord
     * (which shows no names there). A game with only its square icon shows it centered in its tile, uncropped.
     */
    private fun addGameRow(box: LinearLayout, widget: BoardWidget) {
        val card = ActivityCard.inflate(box)
        card.header.text = BoardKinds.title(widget.type)
        val ctx = box.context

        // The card's body is the activity's layout; its padding is kept and its contents replaced by the grid.
        val body = card.image.parent as ViewGroup
        val cardView = body.parent as ViewGroup
        cardView.removeView(body)
        val grid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(body.paddingLeft, body.paddingTop, body.paddingRight, body.paddingBottom)
        }
        val gap = ThemeUi.dp(ctx, 8)
        val imageLayout = Utils.getResId("view_image", "layout")
        var row: LinearLayout? = null
        for ((index, game) in widget.games.withIndex()) {
            if (index % GRID_COLUMNS == 0) {
                row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(
                    row,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (index > 0) topMargin = gap
                    },
                )
            }
            val info = GameCatalog.get(game.id)
            // Discord's rounded image view (the chat box's file preview), portrait like box art.
            val art = LayoutInflater.from(ctx).inflate(imageLayout, row, false) as SimpleDraweeView
            art.aspectRatio = COVER_WIDE.toFloat() / COVER_TALL
            if (info != null && info.coverUrl == null) {
                // Fit inside (Fresco's fit_center, `ScaleType.e`), not cropped.
                (art.hierarchy as? GenericDraweeHierarchy)?.n(com.facebook.drawee.drawable.`ScalingUtils$ScaleType`.e)
            }
            art.contentDescription = info?.name
            showArt(art, info?.art)
            makeOpenable(art, game.id, ripple = false)
            row!!.addView(
                art,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index % GRID_COLUMNS > 0) marginStart = gap
                },
            )
        }
        // Keeps a short last row's tiles the same width as the others.
        val last = row
        while (last != null && last.childCount < GRID_COLUMNS) {
            last.addView(View(ctx), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = gap })
        }
        cardView.addView(grid, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(card.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /**
     * A tap on [view] opens the game's profile: the same sheet a game mention opens (Modern Markdown's). The name is
     * looked up when tapped, since the catalog may still be loading when the card is drawn.
     */
    private fun makeOpenable(view: View, gameId: Long, ripple: Boolean) {
        if (gameId <= 0L) return
        if (ripple && view is FrameLayout) {
            val pressed = TypedValue()
            if (view.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, pressed, true)) {
                view.foreground = view.context.getDrawable(pressed.resourceId)
            }
        }
        view.setOnClickListener { tapped ->
            // The sheet draws store icons from Fixes' own resources; they're the plugin's, the same for every fix.
            GameSheet.fixResources = resources
            GameSheet.open(tapped, gameId.toString(), GameCatalog.get(gameId)?.name)
        }
    }

    private fun showArt(view: SimpleDraweeView, url: String?) {
        try {
            // A plain tile while it loads, or for a game without art (Discord's own placeholders are a file icon
            // and a game controller, which don't fit every game).
            (view.hierarchy as? GenericDraweeHierarchy)?.o(
                1,
                ColorDrawable(ThemeUi.color(view.context, "colorBackgroundSecondaryAlt", 0x33000000)),
            )
        } catch (_: Throwable) {
        }
        view.setImageURI(url)
    }

    /**
     * An app's widget (a Steam profile, an anime list, ...), laid out like Discord's client lays it out from the
     * app's widget layout: the app's name over a card whose top has the title, up to three lines and the image, and
     * whose bottom has stats in rows of three, a progress line, or a list of items. Nothing is drawn until the
     * layout and the person's data for the app have arrived; an app without either is left out.
     */
    private fun addAppWidget(box: LinearLayout, appId: Long, userId: Long) {
        val config = AppWidgets.config(appId) ?: return
        val data = AppWidgets.data(userId, appId) ?: return
        val fill = WidgetFill(data, config.assets)
        val card = ActivityCard.inflate(box)
        card.hideActivityParts()
        card.header.text = GameCatalog.get(appId)?.name ?: "App"

        val top = config.top?.optJSONObject("components")
        val title = fill.line(top?.optJSONObject("title"))
        showLinked(card.title, title ?: "–")
        for ((view, part) in listOf(card.details to "subtitle_1", card.state to "subtitle_2", card.time to "subtitle_3")) {
            val line = fill.line(top?.optJSONObject(part))
            if (line == null) view.visibility = View.GONE else showLinked(view, line)
        }
        val image = fill.image(top?.optJSONObject("hero_image")) ?: fill.image(top?.optJSONObject("contained_image"))
        if (image != null) {
            showArt(card.image, image)
        } else {
            card.image.visibility = View.GONE
        }

        val bottom = config.bottom
        val parts = bottom?.optJSONObject("components")
        if (parts != null) {
            val rows = when (bottom.optString("layout")) {
                "widget_bottom_stats" -> fill.stats(parts)
                "widget_bottom_progress" -> fill.progress(parts)
                "widget_bottom_collection" -> fill.collection(parts)
                else -> emptyList()
            }
            if (rows.isNotEmpty()) addStatGrid(card, rows, bottom.optString("layout") == "widget_bottom_stats")
        }
        box.addView(card.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /**
     * The bottom part of an app widget under the card's own content: a divider, then each (value, label) pair; stats
     * three to a row like Discord's, the rest one per row.
     */
    private fun addStatGrid(card: ActivityCard, items: List<Pair<String, String?>>, grid: Boolean) {
        val ctx = card.root.context
        val body = card.image.parent as ViewGroup
        val cardView = body.parent as ViewGroup
        cardView.removeView(body)
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        column.addView(body)
        val divider = View(ctx).apply { setBackgroundColor(card.details.currentTextColor and 0x00FFFFFF or 0x26000000) }
        column.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ThemeUi.dp(ctx, 1) / 2)))
        val grid3 = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(body.paddingLeft, body.paddingTop, body.paddingRight, body.paddingBottom / 2)
        }
        val perRow = if (grid) 3 else 1
        var row: LinearLayout? = null
        for ((index, item) in items.withIndex()) {
            if (index % perRow == 0) {
                row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                grid3.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = body.paddingBottom / 2
                })
            }
            val cell = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            cell.addView(copyText(card.title, item.first, 2))
            item.second?.let { cell.addView(copyText(card.details, it, 2)) }
            row!!.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        // Keeps a short last row's cells at a third of the width.
        val last = row
        if (last != null && grid) {
            while (last.childCount < perRow) last.addView(View(ctx), LinearLayout.LayoutParams(0, 0, 1f))
        }
        column.addView(grid3)
        cardView.addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** A text view that looks like [model] (one of the card's own). */
    private fun copyText(model: TextView, text: String, lines: Int) = TextView(model.context).apply {
        setTextColor(model.textColors)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, model.textSize)
        typeface = model.typeface
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        this.text = text
    }

    companion object {
        const val ID = "ProfileBoard"

        /** The option Modern profiles shows too. */
        const val MODERN_TABS = "profileBoardModernTabs"
        const val MODERN_TABS_TITLE = "Newer tabs"
        const val MODERN_TABS_ABOUT = "The tabs on profiles look like in newer Discord, with a line under the open one."

        /** `[text](https://link)`: the text, then the link. */
        private val MASKED_LINK: Pattern = Pattern.compile("\\[([^\\]\\n]+)\\]\\((https?://[^)\\s]+)\\)")

        private const val MAIN_TAB = 0
        private const val BOARD_TAB = 1
        private const val ACTIVITY_TAB = 2
        private const val WISH_TAB = 3
        private const val WISH_COLUMNS = 2

        private const val MAX_TAGS = 3
        private const val COVER_WIDE = 64
        private const val ICON_SIZE = 64
        private const val GRID_COLUMNS = 3
        private const val COVER_TALL = 85
    }

    /**
     * App text with Discord's masked links (`[text](https://...)`, which apps put in their widgets) shown as their
     * text, tappable, like Discord's client renders them.
     */
    private fun showLinked(view: TextView, text: String) {
        view.visibility = View.VISIBLE
        val links = MASKED_LINK.matcher(text)
        if (!links.find()) {
            view.text = text
            return
        }
        val shown = SpannableStringBuilder()
        var from = 0
        do {
            shown.append(text, from, links.start())
            val start = shown.length
            shown.append(links.group(1))
            shown.setSpan(URLSpan(links.group(2)), start, shown.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            from = links.end()
        } while (links.find())
        shown.append(text, from, text.length)
        view.text = shown
        view.movementMethod = LinkMovementMethod.getInstance()
    }

    private fun showLine(view: TextView, text: String?) {
        view.text = text ?: ""
        view.visibility = if (text == null) View.GONE else View.VISIBLE
    }
}
