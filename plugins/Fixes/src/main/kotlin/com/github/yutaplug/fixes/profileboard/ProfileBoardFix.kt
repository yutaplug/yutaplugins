package com.github.yutaplug.fixes.profileboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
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
import com.discord.views.segmentedcontrol.CardSegment
import com.discord.views.segmentedcontrol.SegmentedControlContainer
import com.discord.widgets.user.usersheet.WidgetUserSheet
import com.discord.widgets.user.usersheet.WidgetUserSheetViewModel
import com.facebook.drawee.generic.GenericDraweeHierarchy
import com.facebook.drawee.view.SimpleDraweeView
import com.google.android.flexbox.FlexboxLayout
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.ProfileResponses
import com.github.yutaplug.fixes.SegmentedTabs
import com.github.yutaplug.fixes.ThemeUi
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
 * With the "Wish lists" option, a Wish List tab shows the Shop items the person wishes for ([Wishlists]): their
 * pictures and names in a grid on the same kind of card.
 *
 * The tabs (Discord's segmented control, see [SegmentedTabs]) sit under the profile's buttons when there's a board or
 * a wish list, each tab only when the person has it. Board and Wish List hide the sheet's other sections after the
 * tabs and show their own; going back to Profile shows them again and has Discord configure the sheet once more, so
 * every section is as Discord wants it.
 */
internal class ProfileBoardFix :
    Fix(
        "ProfileBoard",
        "Profile board and wish list",
        "Adds Board and Wish List tabs to profiles: the games people put there (their favorite game, games in " +
            "rotation, games they like and games they want to play) and the Shop items they wish for.",
    ) {
    private val wishOption = FixOption(
        "profileBoardWishlist",
        "Wish lists",
        "A Wish List tab with the Shop items people wish for, when they have any.",
        true,
    )

    override val fixOptions get() = listOf(wishOption)

    private var wishes = false

    private val onProfile = ProfileResponses.Listener { _, text ->
        Boards.take(text)
        if (wishes) Wishlists.take(text)
    }

    /** The sheets with a board part, to redraw them when a board or game arrives and to undo them on stop. */
    private val made = ArrayList<WeakReference<SheetBoard>>()

    /**
     * One sheet's tabs, board and wish list, kept as the tabs row's tag. Holds views of its own sheet only; the
     * fragment and its last state (to configure the sheet again) weakly and by value.
     */
    private class SheetBoard(val tabsRow: View, val tabs: SegmentedControlContainer, val box: LinearLayout, val wishBox: LinearLayout) {
        var userId = 0L
        var drawn: Any? = null
        var gamesKnown = -1
        var wishDrawn: Any? = null

        /** The open tab: [PROFILE_TAB], [BOARD_TAB] or [WISH_TAB]. */
        var open = PROFILE_TAB
        val boardOpen get() = open != PROFILE_TAB

        /** The profile card color the tabs are drawn in (see [paintTabs]); null until known. */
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
        Boards.onBoard = { userId -> redraw { it == userId } }
        Wishlists.onLoaded = { userId -> redraw { it == userId } }
        GameCatalog.onFound = { redraw { true } }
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
            (part.box.parent as? ViewGroup)?.removeView(part.box)
            (part.wishBox.parent as? ViewGroup)?.removeView(part.wishBox)
        }
        made.clear()
        Boards.clear()
        Wishlists.clear()
        GameCatalog.clear()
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
        val tabs = SegmentedTabs.make(ctx, if (wishes) listOf("Profile", "Board", "Wish List") else listOf("Profile", "Board")) ?: return null
        val side = ThemeUi.dp(ctx, 16)
        val tabsRow = FrameLayout(ctx).apply {
            setPadding(side, ThemeUi.dp(ctx, 12), side, ThemeUi.dp(ctx, 4))
            visibility = View.GONE
            addView(tabs, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val wishBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val part = SheetBoard(tabsRow, tabs, box, wishBox)
        tabsRow.tag = part
        tabs.a(0)
        tabs.setOnSegmentSelectedChangeListener { index ->
            tabs.setSelectedIndex(index)
            if (index == PROFILE_TAB) closeBoard(part, reconfigure = true) else openTab(part, index)
            // After the switch: the highlight follows the open tab.
            paintTabs(part)
        }

        val buttons = content.findViewById<View>(Utils.getResId("user_sheet_profile_actions_container", "id"))
        val at = if (buttons != null && buttons.parent === content) content.indexOfChild(buttons) + 1 else Math.min(1, content.childCount)
        val wide = ViewGroup.LayoutParams.MATCH_PARENT
        val tall = ViewGroup.LayoutParams.WRAP_CONTENT
        content.addView(tabsRow, at, LinearLayout.LayoutParams(wide, tall))
        content.addView(box, at + 1, LinearLayout.LayoutParams(wide, tall))
        content.addView(wishBox, at + 2, LinearLayout.LayoutParams(wide, tall))
        made.removeAll { it.get() == null }
        made.add(WeakReference(part))
        return part
    }

    /** Shows the Board or Wish List tab in place of the profile's sections. */
    private fun openTab(part: SheetBoard, tab: Int) {
        if (part.open == tab) return
        val fromProfile = part.open == PROFILE_TAB
        part.open = tab
        if (fromProfile) hideSections(part)
        part.box.visibility = if (tab == BOARD_TAB) View.VISIBLE else View.GONE
        part.wishBox.visibility = if (tab == WISH_TAB) View.VISIBLE else View.GONE
    }

    /** Back to the profile: its sections as they were, then configured again by Discord when [reconfigure]. */
    private fun closeBoard(part: SheetBoard, reconfigure: Boolean) {
        part.open = PROFILE_TAB
        part.box.visibility = View.GONE
        part.wishBox.visibility = View.GONE
        for ((view, visibility) in part.hidden) view.visibility = visibility
        part.hidden.clear()
        if (part.tabs.childCount > 0) part.tabs.setSelectedIndex(0)
        paintTabs(part)
        if (!reconfigure) return
        val fragment = part.sheet?.get() ?: return
        val state = part.lastState ?: return
        try {
            configureUi.invoke(fragment, state)
        } catch (e: Throwable) {
            logger.error("Couldn't redraw the profile", e)
        }
    }

    /** Hides every section after the tabs (except the board), remembering what each was. */
    private fun hideSections(part: SheetBoard) {
        val content = part.tabsRow.parent as? ViewGroup ?: return
        var i = content.indexOfChild(part.tabsRow) + 1
        while (i < content.childCount) {
            val child = content.getChildAt(i++)
            if (child === part.box || child === part.wishBox || child.visibility == View.GONE) continue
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
        // A tab whose content went away; not configured again here: this can run inside Discord's own configureUI.
        if (part.open == BOARD_TAB && !hasBoard || part.open == WISH_TAB && !hasWishes) closeBoard(part, reconfigure = false)
        showSegment(part, BOARD_TAB, hasBoard)
        showSegment(part, WISH_TAB, hasWishes)
        part.tabsRow.visibility = if (hasBoard || hasWishes) View.VISIBLE else View.GONE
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

    /**
     * Gives the board's cards the sheet's own card look (About Me's card, which Profile effects makes see-through
     * over the profile colors), whichever of the two drew last.
     */
    /**
     * The Profile and Board tabs in the profile's colors, like its cards: the control's background is the card
     * color, the selected tab a lighter (or, on a light color, darker) shade of it, and the titles white or dark to
     * stay readable. Discord's segments reset their own colors on every selection, so this runs after each one.
     */
    private fun paintTabs(part: SheetBoard) {
        val color = part.tabColor ?: return
        // Profile cards are often see-through over the profile gradient; the shade keeps that, so the color shows.
        val light = Color.alpha(color) > 0xCC && androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.5
        part.tabs.backgroundTintList = ColorStateList.valueOf(color)
        val selected = androidx.core.graphics.ColorUtils.compositeColors(if (light) 0x26000000 else 0x33FFFFFF, color)
        val textOn = if (light) 0xFF060607.toInt() else -0x1
        val textOff = if (light) 0x99060607.toInt() else 0x99FFFFFF.toInt()
        val chosen = part.open
        var i = 0
        while (i < part.tabs.childCount) {
            val segment = part.tabs.getChildAt(i) as? CardSegment
            if (segment != null) {
                val on = i == chosen
                segment.setCardBackgroundColor(if (on) selected else Color.TRANSPARENT)
                segment.findViewById<TextView>(Utils.getResId("card_segment_text", "id"))?.setTextColor(if (on) textOn else textOff)
            }
            i++
        }
    }

    private fun matchCards(part: SheetBoard) {
        val content = part.tabsRow.parent as? ViewGroup ?: return
        val model = content.findViewById<CardView>(Utils.getResId("about_me_card", "id")) ?: return
        val color = model.cardBackgroundColor
        if (part.tabColor != color.defaultColor) {
            part.tabColor = color.defaultColor
            paintTabs(part)
        }
        val elevation = model.cardElevation
        for (box in arrayOf(part.box, part.wishBox)) {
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

    /** Shows or hides one of the tabs; the others keep their places, so a tab's index stays its own. */
    private fun showSegment(part: SheetBoard, tab: Int, shown: Boolean) {
        if (tab >= part.tabs.childCount) return
        val segment = part.tabs.getChildAt(tab)
        val visibility = if (shown) View.VISIBLE else View.GONE
        if (segment.visibility != visibility) segment.visibility = visibility
    }

    /**
     * The wish list: one card titled Wish List with the items in a grid, two to a row, each its picture (a bundle's in
     * two layers, Nitro with Discord's own Nitro art) over its name and what kind of item it is.
     */
    private fun addWishlist(box: LinearLayout, items: List<WishItem>) {
        val card = ActivityCard.inflate(box)
        card.header.text = "Wish List"
        val ctx = box.context
        val body = card.image.parent as ViewGroup
        val cardView = body.parent as ViewGroup
        cardView.removeView(body)
        val grid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(body.paddingLeft, body.paddingTop, body.paddingRight, body.paddingBottom)
        }
        val gap = ThemeUi.dp(ctx, 12)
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
                wishTile(card, item),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index % WISH_COLUMNS > 0) marginStart = gap
                },
            )
        }
        val last = row
        while (last != null && last.childCount < WISH_COLUMNS) {
            last.addView(View(ctx), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = gap })
        }
        cardView.addView(grid, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(card.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun wishTile(card: ActivityCard, item: WishItem): View {
        val ctx = card.root.context
        val tile = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val imageLayout = Utils.getResId("view_image", "layout")
        val picture = FrameLayout(ctx)
        // The first layer sets the square's size; the rest are drawn over it.
        val base = LayoutInflater.from(ctx).inflate(imageLayout, picture, false) as SimpleDraweeView
        base.aspectRatio = 1f
        base.contentDescription = item.name
        picture.addView(base, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (item.nitro) {
            Utils.getResId("drawable_bg_nitro_gradient", "drawable").takeIf { it != 0 }?.let { base.setBackgroundResource(it) }
            val logo = android.widget.ImageView(ctx)
            Utils.getResId("drawable_ic_nitro", "drawable").takeIf { it != 0 }?.let { logo.setImageResource(it) }
            val pad = ThemeUi.dp(ctx, 20)
            logo.setPadding(pad, pad, pad, pad)
            logo.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            picture.addView(logo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else if (item.background != null) {
            showArt(base, item.background)
            val front = LayoutInflater.from(ctx).inflate(imageLayout, picture, false) as SimpleDraweeView
            (front.hierarchy as? GenericDraweeHierarchy)?.n(com.facebook.drawee.drawable.`ScalingUtils$ScaleType`.e)
            front.setImageURI(item.image)
            picture.addView(front, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else {
            // Decorations and nameplates are see-through or wide: shown whole on the plain tile.
            (base.hierarchy as? GenericDraweeHierarchy)?.n(com.facebook.drawee.drawable.`ScalingUtils$ScaleType`.e)
            showArt(base, item.image)
        }
        tile.addView(picture, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val gap = ThemeUi.dp(ctx, 6)
        tile.addView(
            copyText(card.title, item.name, 2),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = gap },
        )
        val kind = listOfNotNull(item.kind, if (item.owned) "Owned" else null).joinToString(" · ")
        if (kind.isNotEmpty()) tile.addView(copyText(card.details, kind, 1))
        return tile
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

    private companion object {
        /** `[text](https://link)`: the text, then the link. */
        val MASKED_LINK: Pattern = Pattern.compile("\\[([^\\]\\n]+)\\]\\((https?://[^)\\s]+)\\)")

        const val PROFILE_TAB = 0
        const val BOARD_TAB = 1
        const val WISH_TAB = 2
        const val WISH_COLUMNS = 2

        const val MAX_TAGS = 3
        const val COVER_WIDE = 64
        const val ICON_SIZE = 64
        const val GRID_COLUMNS = 3
        const val COVER_TALL = 85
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
