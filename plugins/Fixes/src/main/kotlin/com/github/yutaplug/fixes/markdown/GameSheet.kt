package com.github.yutaplug.fixes.markdown

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.discord.player.MediaType
import com.discord.stores.StoreStream
import com.discord.widgets.media.WidgetMedia
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.button.MaterialButton
import com.lytefast.flexinput.R
import java.text.NumberFormat

/** A game's profile, as newer Discord shows it, opened from a game mention. */
class GameSheet : BottomSheet() {
    @Volatile private var open = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val args = arguments
        val id = args?.getLong(GAME_ID) ?: 0L
        if (id <= 0L) {
            dismissAllowingStateLoss()
            return
        }
        open = true
        val known = GameDetails(title = args?.getString(GAME_NAME))
        linearLayout.setPadding(0, 0, 0, dp(24))
        linearLayout.setBackgroundColor(color("colorBackgroundPrimary"))
        show(id, known, loading = true)
        Utils.threadPool.execute {
            val details = try {
                GameDetails.load(id)
            } catch (e: Throwable) {
                logger.error("Could not load game $id", e)
                null
            }
            Utils.mainThread.post { if (open && isAdded) show(id, details ?: known, loading = false, failed = details == null) }
        }
    }

    override fun onStart() {
        super.onStart()
        // A full page in newer Discord: open all the way up.
        view?.post {
            val sheet = dialog?.findViewById<View>(Utils.getResId("design_bottom_sheet", "id")) ?: return@post
            val behavior = BottomSheetBehavior.from(sheet)
            behavior.setSkipCollapsed(true)
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED)
        }
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    private fun show(id: Long, game: GameDetails, loading: Boolean, failed: Boolean = false) {
        linearLayout.removeAllViews()
        banner(id, game)
        when {
            loading -> linearLayout.addView(muted("Loading…"), side(top = 16))
            failed -> linearLayout.addView(muted("This game's profile couldn't be loaded."), side(top = 16))
            else -> {
                if (game.shots.isNotEmpty()) shots(game)
                for (store in game.stores) store(store)
                game.scores?.let { scores(it) }
                game.about?.let { summary(it) }
                facts(game)
                if (game.sites.isNotEmpty()) {
                    section("Links")
                    for ((label, url) in game.sites) {
                        val link = body(label).apply {
                            setTextColor(color("colorTextLink"))
                            minHeight = dp(40)
                            gravity = Gravity.CENTER_VERTICAL
                            setOnClickListener { browse(url) }
                        }
                        linearLayout.addView(link, side())
                    }
                }
            }
        }
    }

    // region parts

    /** The artwork fading into the sheet, with the cover (or icon), rank, name and genres over it. */
    private fun banner(id: Long, game: GameDetails) {
        val ctx = requireContext()
        val page = color("colorBackgroundPrimary")
        val hasArt = game.art != null
        val banner = FrameLayout(ctx)
        if (hasArt) {
            banner.addView(SimpleDraweeView(ctx).apply { setImageURI(game.art) }, FrameLayout.LayoutParams(-1, -1))
            val fade = View(ctx)
            fade.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(90, 0, 0, 0), (170 shl 24) or (page and 0xFFFFFF), page),
            )
            banner.addView(fade, FrameLayout.LayoutParams(-1, -1))
        }
        val overlay = LinearLayout(ctx).apply {
            gravity = Gravity.BOTTOM
            setPadding(dp(20), dp(if (hasArt) 72 else 24), dp(20), dp(16))
        }
        val cover = game.coverImage ?: game.iconHash?.let { GameDetails.cdn("app-icons/$id/$it.png", 256) }
        if (cover != null) {
            val image = SimpleDraweeView(ctx).apply {
                setBackgroundColor(color("colorBackgroundTertiary"))
                setImageURI(cover)
            }
            clipCorners(image, 8)
            val size = if (game.coverImage != null) LinearLayout.LayoutParams(dp(112), dp(150)) else LinearLayout.LayoutParams(dp(96), dp(96))
            overlay.addView(image, size)
        }
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val rank = game.rank
        if (rank != null && rank >= 1 && rank <= 100) column.addView(rankBadge(rank), LinearLayout.LayoutParams(-2, -2))
        val title = TextView(ctx, null, 0, R.i.UiKit_TextView_H1_Bold).apply {
            text = game.title ?: "Unknown game"
            textSize = 28f
            setTextColor(if (hasArt) Color.WHITE else color("colorHeaderPrimary"))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        column.addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        if (game.kinds.isNotEmpty()) {
            val genres = TextView(ctx, null, 0, R.i.UiKit_TextView).apply {
                text = game.kinds.take(2).joinToString(", ")
                textSize = 16f
                setTextColor(if (hasArt) Color.argb(230, 255, 255, 255) else color("colorTextMuted"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            column.addView(genres)
        }
        overlay.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) })
        banner.addView(overlay, FrameLayout.LayoutParams(-1, -2))
        linearLayout.addView(banner, LinearLayout.LayoutParams(-1, -2))
    }

    private fun rankBadge(rank: Int): View {
        val ctx = requireContext()
        val badge = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(3), dp(12), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(100).toFloat()
            }
        }
        ownDrawable("game_rank_trophy")?.let {
            val trophy = ImageView(ctx).apply { setImageDrawable(it) }
            badge.addView(trophy, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
        }
        badge.addView(
            TextView(ctx, null, 0, R.i.UiKit_TextView_Bold).apply {
                text = "#$rank GLOBAL RANK"
                textSize = 13f
                setTextColor(Color.BLACK)
            },
        )
        return badge
    }

    /** Trailers and screenshots, side by side a page at a time; tapping one opens Discord's media viewer. */
    private fun shots(game: GameDetails) {
        val ctx = requireContext()
        val width = resources.displayMetrics.widthPixels - dp(68)
        // Pictures are 16:9.
        val tall = width * 9 / 16
        val list = RecyclerView(ctx)
        list.layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
        list.setPadding(dp(20), 0, dp(20), 0)
        list.clipToPadding = false
        list.overScrollMode = View.OVER_SCROLL_NEVER
        list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = game.shots.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val card = FrameLayout(ctx)
                card.setBackgroundColor(Color.BLACK)
                clipCorners(card, 16)
                return object : RecyclerView.ViewHolder(card) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val shot = game.shots[position]
                val card = holder.itemView as FrameLayout
                card.removeAllViews()
                val place = RecyclerView.LayoutParams(width, tall)
                // A gap after each picture but the last.
                if (position < game.shots.size - 1) place.marginEnd = dp(10)
                card.layoutParams = place
                shot.backdrop?.let { card.addView(SimpleDraweeView(ctx).apply { setImageURI(it) }, FrameLayout.LayoutParams(-1, -1)) }
                card.addView(SimpleDraweeView(ctx).apply { setImageURI(shot.image) }, FrameLayout.LayoutParams(-1, -1))
                if (shot.clip != null) card.addView(playBadge(), FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
                card.setOnClickListener { view(game.title ?: "", shot) }
            }
        }
        PagerSnapHelper().attachToRecyclerView(list)
        linearLayout.addView(list, LinearLayout.LayoutParams(-1, tall).apply { bottomMargin = dp(20) })
    }

    private fun playBadge() = ImageView(requireContext()).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        setPadding(dp(10), dp(10), dp(10), dp(10))
        val id = Utils.getResId("ic_play_arrow_24dp", "drawable")
        if (id != 0) {
            ContextCompat.getDrawable(context, id)?.mutate()?.let {
                it.setTint(Color.BLACK)
                setImageDrawable(it)
            }
        }
    }

    /** A store button, Discord's secondary button with the store's icon. */
    private fun store(store: GameStoreLink) {
        val ctx = requireContext()
        val button = MaterialButton(ContextThemeWrapper(ctx, R.i.UiKit_Material_Button_Secondary), null, 0)
        button.text = store.label
        button.isAllCaps = false
        button.textSize = 16f
        storeIcon(store.category)?.let {
            button.icon = it
            button.iconTint = null
            button.iconSize = dp(24)
            button.iconPadding = dp(10)
            button.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        }
        button.setOnClickListener { browse(store.url) }
        linearLayout.addView(button, side(bottom = 8).apply { height = dp(52) })
    }

    /** This plugin's store icons, or Discord's own connection icons for Steam and Battle.net. */
    private fun storeIcon(category: Int): Drawable? {
        val lightTheme = StoreStream.getUserSettingsSystem().theme == "light"
        OWN_STORE_ICONS[category]?.let { return ownDrawable(it + if (lightTheme) "_light" else "") }
        val (onDark, onLight) = DISCORD_STORE_ICONS[category] ?: return null
        val res = Utils.getResId(if (lightTheme) onLight else onDark, "drawable")
        return if (res == 0) null else ContextCompat.getDrawable(requireContext(), res)
    }

    private fun scores(scores: GameScores) {
        section("Reviews")
        val critic = scores.criticScore
        if (critic != null) {
            val tier = scores.criticTier?.takeIf { it >= 1 && it <= 4 }
            val card = scoreCard("OpenCritic", scores.criticUrl)
            if (tier != null) {
                val mascot = SimpleDraweeView(requireContext()).apply {
                    setImageURI("https://img.opencritic.com/mighty-man/${CRITIC_TIERS[tier - 1].first}.png")
                }
                card.addView(mascot, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(16) })
            }
            val ring = TextView(requireContext(), null, 0, R.i.UiKit_TextView_Bold).apply {
                text = critic.toString()
                textSize = 17f
                gravity = Gravity.CENTER
                setTextColor(color("colorHeaderPrimary"))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(3), if (tier != null) CRITIC_TIERS[tier - 1].second else color("colorTextMuted"))
                }
            }
            card.addView(ring, LinearLayout.LayoutParams(dp(46), dp(46)))
            linearLayout.addView(card, side(bottom = 8))
        }
        val rating = scores.steamShare
        if (rating != null) {
            val count = scores.steamReviews ?: 0
            val card = scoreCard("Steam", scores.steamUrl)
            val verdict = steamVerdict(rating, count)
            val column = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            column.addView(
                TextView(requireContext(), null, 0, R.i.UiKit_TextView_Bold).apply {
                    text = verdict.first
                    textSize = 15f
                    setTextColor(verdict.second)
                },
            )
            val percent = Math.round(rating * 100)
            column.addView(muted("$percent% of ${NumberFormat.getIntegerInstance().format(count)} reviews"))
            card.addView(column)
            linearLayout.addView(card, side(bottom = 8))
        }
    }

    private fun scoreCard(title: String, url: String?): LinearLayout {
        val ctx = requireContext()
        val card = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(76)
            setPadding(dp(20), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), color("colorBackgroundModifierAccent"))
            }
        }
        val name = TextView(ctx, null, 0, R.i.UiKit_TextView_Semibold).apply {
            text = title
            textSize = 17f
            setTextColor(color("colorHeaderPrimary"))
        }
        card.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        if (url != null) card.setOnClickListener { browse(url) }
        return card
    }

    /** Steam's own words for a rating, by the share of positive reviews and how many there are. */
    private fun steamVerdict(rating: Double, count: Int): Pair<String, Int> {
        for (step in STEAM_VERDICTS) {
            if (rating >= step.lowest && count >= step.reviews) return step.words to step.color
        }
        return "Negative" to STEAM_RED
    }

    /** One of Steam's verdicts: from which share of positive reviews, and from how many reviews. */
    private class Verdict(val lowest: Double, val reviews: Int, val words: String, val color: Int)

    /** The description, three lines until "Show more" is tapped (only shown when it's longer). */
    private fun summary(summary: String) {
        val text = body(summary).apply {
            textSize = 16f
            maxLines = SUMMARY_LINES
            ellipsize = TextUtils.TruncateAt.END
        }
        linearLayout.addView(text, side(top = 16))
        val more = body("Show more").apply {
            textSize = 16f
            setTextColor(color("colorTextLink"))
            visibility = View.GONE
        }
        more.setOnClickListener {
            val expand = text.maxLines != Int.MAX_VALUE
            text.maxLines = if (expand) Int.MAX_VALUE else SUMMARY_LINES
            more.text = if (expand) "Show less" else "Show more"
        }
        linearLayout.addView(more, side(bottom = 8))
        text.post {
            val drawn = text.layout ?: return@post
            val last = drawn.lineCount - 1
            // Cut short: offer the rest.
            if (last >= 0 && drawn.getEllipsisCount(last) > 0) more.visibility = View.VISIBLE
        }
    }

    private fun facts(game: GameDetails) {
        val facts = ArrayList<Pair<String, String>>()
        game.released?.let { facts.add("Released" to it) }
        fun list(one: String, many: String, names: List<String>) {
            if (names.isNotEmpty()) facts.add((if (names.size == 1) one else many) to names.joinToString(", "))
        }
        list("Developer", "Developers", game.madeBy)
        list("Publisher", "Publishers", game.publishedBy)
        list("Platforms", "Platforms", game.runsOn)
        if (facts.isEmpty()) return
        section("Details")
        for ((label, value) in facts) {
            linearLayout.addView(muted(label), side(top = 4))
            linearLayout.addView(body(value), side(bottom = 8))
        }
    }

    // endregion

    // region views

    private fun section(title: String) {
        val view = TextView(requireContext(), null, 0, R.i.UiKit_TextView_H2_Bold).apply {
            text = title
            textSize = 18f
            setTextColor(color("colorHeaderPrimary"))
        }
        linearLayout.addView(view, side(top = 24, bottom = 12))
    }

    private fun body(value: String) = TextView(requireContext(), null, 0, R.i.UiKit_TextView).apply {
        text = value
        textSize = 15f
        setTextColor(color("colorTextNormal"))
        setPadding(0, 0, 0, 0)
    }

    private fun muted(value: String) = TextView(requireContext(), null, 0, R.i.UiKit_TextView).apply {
        text = value
        textSize = 13f
        setTextColor(color("colorTextMuted"))
        setPadding(0, 0, 0, 0)
    }

    /** Full width, with the page's side margins. */
    private fun side(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(dp(20), dp(top), dp(20), dp(bottom))
    }

    /** Clips a view to rounded corners. */
    private class Corners(private val roundness: Float) : ViewOutlineProvider() {
        override fun getOutline(target: View, outline: Outline) = outline.setRoundRect(0, 0, target.width, target.height, roundness)
    }

    private fun clipCorners(target: View, radiusDp: Int) {
        target.outlineProvider = Corners(dp(radiusDp).toFloat())
        target.clipToOutline = true
    }

    private fun color(attribute: String) = ThemeUi.color(requireContext(), attribute, Color.GRAY)

    private fun dp(value: Int) = ThemeUi.dp(requireContext(), value)

    private fun ownDrawable(name: String): Drawable? {
        val res = fixResources ?: return null
        val found = res.getIdentifier(name, "drawable", OWN_PACKAGE)
        return if (found == 0) null else ResourcesCompat.getDrawable(res, found, null)
    }

    // endregion

    // region opening

    /** In Discord's own viewer; its public ways in want a message attachment or embed, so this calls its inner one. */
    private fun view(title: String, shot: GameShot) {
        val ctx = requireContext()
        try {
            val viewer = WidgetMedia::class.java.getDeclaredField("Companion").get(null)!!
            val launch = viewer.javaClass.getDeclaredMethod(
                "launch",
                Context::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                Int::class.javaObjectType,
                Int::class.javaObjectType,
                MediaType::class.java,
            )
            launch.isAccessible = true
            val video = shot.clip
            launch.invoke(
                viewer,
                ctx,
                title,
                video ?: shot.image,
                video,
                if (video != null) shot.backdrop ?: shot.image else shot.image,
                shot.pixelsWide,
                shot.pixelsHigh,
                if (video != null) MediaType.VIDEO else null,
            )
        } catch (e: Throwable) {
            logger.error("Could not open game media", e)
            browse(shot.clip ?: shot.image)
        }
    }

    private fun browse(url: String) {
        try {
            requireContext().startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Utils.showToast("Couldn't open link")
        }
    }

    // endregion

    companion object {
        private fun activityOf(start: Context): FragmentActivity? {
            var at: Context? = start
            while (at != null) {
                if (at is FragmentActivity) return at
                at = (at as? ContextWrapper)?.baseContext
            }
            return null
        }

        private const val GAME_ID = "game_id"
        private const val GAME_NAME = "game_name"
        private const val SUMMARY_LINES = 3
        private const val OWN_PACKAGE = "com.github.yutaplug.fixes"

        private val STEAM_BLUE = Color.rgb(102, 192, 244)
        private val STEAM_BROWN = Color.rgb(185, 160, 116)
        private val STEAM_RED = Color.rgb(163, 76, 37)

        /** Best first; the first one a game reaches is its verdict. */
        private val STEAM_VERDICTS = listOf(
            Verdict(0.95, 500, "Overwhelmingly Positive", STEAM_BLUE),
            Verdict(0.8, 50, "Very Positive", STEAM_BLUE),
            Verdict(0.8, 0, "Positive", STEAM_BLUE),
            Verdict(0.7, 0, "Mostly Positive", STEAM_BLUE),
            Verdict(0.4, 0, "Mixed", STEAM_BROWN),
            Verdict(0.2, 0, "Mostly Negative", STEAM_RED),
        )

        /** OpenCritic's tiers, best first: their mascot picture's name and their color. */
        private val CRITIC_TIERS = listOf(
            "mighty-man" to Color.rgb(252, 67, 10),
            "strong-man" to Color.rgb(158, 0, 180),
            "fair-man" to Color.rgb(74, 161, 206),
            "weak-man" to Color.rgb(128, 176, 106),
        )

        /** Store icons this plugin ships (a `_light` version for the light theme), by IGDB website category. */
        private val OWN_STORE_ICONS = mapOf(16 to "game_store_epicgames", 21 to "game_store_riotgames", 22 to "game_store_roblox")

        /** Discord's own icons for the other stores: for dark themes, then the light theme. */
        private val DISCORD_STORE_ICONS = mapOf(
            13 to ("ic_account_steam_white_24dp" to "ic_account_steam_light_24dp"),
            20 to ("ic_account_battlenet_light_and_dark_24dp" to "ic_account_battlenet_light_and_dark_24dp"),
        )
        private val logger = Logger("Fixes/Markdown")

        /** The Fixes plugin's resources, for its own drawables. */
        @Volatile internal var fixResources: Resources? = null

        internal fun open(from: View, id: String, name: String?) {
            val gameId = id.toLongOrNull() ?: return
            if (gameId <= 0) return
            val activity = activityOf(from.context) ?: Utils.appActivity
            val fragments = activity.supportFragmentManager
            if (fragments.isStateSaved) return
            val sheet = GameSheet()
            sheet.arguments = Bundle().apply {
                putLong(GAME_ID, gameId)
                if (name != null) putString(GAME_NAME, name)
            }
            sheet.show(fragments, "GameSheet")
        }
    }
}
