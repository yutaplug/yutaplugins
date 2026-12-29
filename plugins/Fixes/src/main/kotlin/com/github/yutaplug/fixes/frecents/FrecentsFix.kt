package com.github.yutaplug.fixes.frecents

import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import com.discord.api.sticker.Sticker
import com.discord.api.channel.Channel
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.EmojiSet
import com.discord.models.gifpicker.dto.ModelGif
import com.discord.models.gifpicker.domain.ModelGifCategory
import com.discord.stores.StoreEmoji
import com.discord.stores.StoreGifPicker
import com.discord.stores.StoreMediaFavorites
import com.discord.stores.StoreStickers
import com.discord.stores.StoreStream
import com.discord.widgets.chat.input.autocomplete.sources.EmojiAutocompletableSource
import com.discord.widgets.chat.input.gifpicker.GifAdapterItem
import com.discord.widgets.chat.input.gifpicker.GifCategoryItem
import com.discord.widgets.chat.input.gifpicker.GifCategoryViewHolder
import com.discord.widgets.chat.input.gifpicker.GifPickerViewModel
import com.discord.widgets.chat.input.gifpicker.GifViewHolder
import com.discord.widgets.chat.input.gifpicker.WidgetGifCategory
import com.discord.widgets.media.WidgetMedia
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.copytoast.CopiedMessage
import com.github.yutaplug.fixes.gifpicker.GifPickerImages
import com.lytefast.flexinput.viewmodel.FlexInputState
import de.robv.android.xposed.XC_MethodHook
import rx.Observable
import rx.functions.Func2
import rx.subjects.BehaviorSubject
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Favorites and recents from newer Discord, synced with your account ([FrecencyStore]) instead of kept on the phone:
 *
 * - Emoji picker: Favorites and Frequently Used are your account's, in Discord's order. Favoriting an emoji in 126.21's
 *   emoji sheet (tap an emoji in a message) saves it to your account, and emojis you use count for your recents.
 * - Sticker picker: Recent stickers are your account's, and stickers you send count for them. Your favorite stickers
 *   come first ([FavoriteStickers]).
 * - GIF picker: a Favorites category comes first, with your favorite GIFs, newest first.
 * - A GIF opened in the chat (the fullscreen viewer) has a star in its top bar to favorite or unfavorite it.
 *
 * 126.21's own lists stay as they are underneath: with the fix off, or before your settings load, the pickers show them.
 */
internal class FrecentsFix :
    Fix(
        "Frecents",
        "Synced favorites and recents",
        "Your favorite emojis, stickers and GIFs and your most used emojis and stickers come from your Discord account, like " +
            "on newer Discord and desktop, and what you use or favorite here is saved there too. The GIF picker gets " +
            "a Favorites category, and a GIF opened in the chat has a star in the top bar to favorite it. Favorite " +
            "stickers come first in the sticker picker: hold a sticker there, or tap one in the chat, to add it.",
    ) {
    /** Set while `onEmojiUsed(Emoji)` runs, so its call to `onEmojiUsed(String)` doesn't count the use twice. */
    private val countingEmoji = ThreadLocal<Boolean>()

    /** Set while the chat box's emoji suggestions ask for their emoji set, which is left as Discord's ([patchEmojis]). */
    private val forSuggestions = ThreadLocal<Boolean>()

    private val anyMediaOption = FixOption(
        "frecentsAnyMedia",
        "Favorite any media",
        "The star in the media viewer's top bar shows on every picture and video too, not only GIFs. Like newer " +
            "Discord, they're saved to your account with your favorite GIFs and show in the GIF picker's Favorites.",
        false,
    )

    private val keepUsedOption = FixOption(
        "frecentsKeepFrequentlyUsed",
        "Don't add used emojis to Frequently Used",
        "Emojis you use aren't counted, so Frequently Used stays as it is, on this phone and on your account.",
        false,
    )

    private val holdOption = FixOption(
        "frecentsHoldWhileOpen",
        "Update recents when the picker closes",
        "Frequently Used emojis and recent stickers keep their order while the emoji and sticker pickers are open, " +
            "so what you use doesn't move under your finger. They update when you close the picker.",
        true,
    )

    override val fixOptions get() = listOf(anyMediaOption, keepUsedOption, holdOption)

    /** The options are read where they're used (the star is added each time the viewer opens), so no restart. */
    override fun onOptionChanged(option: FixOption) {}

    /** Open GIF pickers and the categories they were last given, to redraw them when favorites change. */
    private val gifPickers = WeakHashMap<GifPickerViewModel, GifPickerViewModel.StoreState>()

    /** The favorite emojis last copied into 126.21's own favorites. */
    private var mirrored: List<String>? = null

    private val onChange: () -> Unit = { changed() }

    private val favoriteStickers by lazy { FavoriteStickers(patcher, logger) }

    /**
     * Whether the chat's expression tray (emoji, GIF and sticker pickers) is open. While it is, the recents each picker
     * shows keep their order ([Held]), so using an emoji doesn't move the others under your finger; they catch up
     * when it closes, like newer Discord.
     */
    @Volatile private var trayOpen = false

    /** Whether a picker held back a newer order while the tray was open, so it's shown again when the tray closes. */
    @Volatile private var heldBack = false

    /**
     * One picker's recents (emojis or stickers) as it last showed them. Whatever the list comes from, your account's
     * or, before that loads, 126.21's own (which reorders on every use), it's held while the tray is open. Each picker
     * has its own, so one opened later starts from the current order.
     */
    private inner class Held<T> {
        @Volatile private var shown: List<T>? = null

        fun pass(fresh: List<T>): List<T> {
            val held = shown
            if (trayOpen && held != null && isOptionOn(holdOption)) {
                if (held != fresh) heldBack = true
                return held
            }
            shown = fresh
            return fresh
        }
    }

    /** Follows the tray from the chat box's own state; when it closes, the pickers get the recents' new order. */
    private fun patchTray() {
        patcher.patch(
            // On the device R8 left only invoke(Object): jadx shows a typed invoke(FlexInputState) that isn't in the dex,
            // and asking for it made this fail for everyone, so recents moved while the tray was open.
            Class.forName("com.lytefast.flexinput.fragment.FlexInputFragment\$d")
                .getDeclaredMethod("invoke", Any::class.java),
            Hook { call ->
                val open = (call.args[0] as? FlexInputState)?.i ?: return@Hook
                if (open == trayOpen) return@Hook
                trayOpen = open
                if (open || !heldBack) return@Hook
                heldBack = false
                FrecencyStore.refresh()
            },
        )
    }

    private val handleGifCategories by lazy {
        GifPickerViewModel::class.java
            .getDeclaredMethod("handleStoreState", GifPickerViewModel.StoreState::class.java)
            .apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patchEmojis()
        patchStickers()
        try {
            favoriteStickers.start()
        } catch (e: Throwable) {
            logger.error("Couldn't add favorite stickers", e)
        }
        try {
            patchTray()
        } catch (e: Throwable) {
            logger.warn("Couldn't follow the expression tray, recents may move while it's open: $e")
        }
        patchGifPicker()
        MediaFavorites.start(settings)

        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                try {
                    GifStar.add(call.thisObject as WidgetMedia, resources, isOptionOn(anyMediaOption), plugin.hasNewIcons())
                } catch (e: Throwable) {
                    logger.error("Couldn't add the favorite star to the media viewer", e)
                }
            },
        )
        FrecencyStore.addListener(onChange)
        VideoStills.start(context)
        FrecencyStore.start(id)
    }

    override fun stop(context: Context) {
        FrecencyStore.removeListener(onChange)
        favoriteStickers.stop()
        FrecencyStore.stop(id)
        VideoStills.stop()
        AttachmentLinks.stop()

        MediaFavorites.stop()
        mirrored = null
        trayOpen = false
        heldBack = false
        GifSearch.reset()
        // Open GIF pickers lose the Favorites category (the store is stopped, so the hook adds none).
        for ((picker, state) in openGifPickers()) redraw(picker, state)
        gifPickers.clear()
    }

    /** The open GIF pickers, copied out (a WeakHashMap's entries can lose their key while iterated). */
    private fun openGifPickers(): List<Pair<GifPickerViewModel, GifPickerViewModel.StoreState>> {
        val out = ArrayList<Pair<GifPickerViewModel, GifPickerViewModel.StoreState>>()
        for (entry in gifPickers.entries) {
            val picker = entry.key ?: continue
            out.add(picker to entry.value)
        }
        return out
    }

    // region emojis

    private fun patchEmojis() {
        // The chat box's emoji suggestions (typing :name:) only use the emoji lists, never recents or favorites, and
        // are rebuilt from scratch for every set they get: thousands of emojis sorted again. Given the synced set, that
        // happened on every emoji used (each use changes the recents), and while it ran, the chat box was late to
        // learn which :name: in it were emojis, so a message sent right after picking one sent the plain :name:.
        patcher.patch(
            EmojiAutocompletableSource::class.java.getDeclaredMethod("observeEmojiAutocompletables", Channel::class.java),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) = forSuggestions.set(true)

                override fun afterHookedMethod(param: MethodHookParam) = forSuggestions.set(false)
            },
        )
        patcher.patch(
            StoreEmoji::class.java.getDeclaredMethod(
                "getEmojiSet",
                StoreEmoji.EmojiContext::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            ),
            Hook { call ->
                // Discord's own set for the suggestions, which only changes when your emojis do.
                if (forSuggestions.get() == true) return@Hook
                @Suppress("UNCHECKED_CAST")
                val original = call.result as? Observable<EmojiSet> ?: return@Hook
                val held = Held<Emoji>()
                call.result = Observable.j(
                    original,
                    FrecencyStore.changes,
                    Func2<EmojiSet?, Long?, EmojiSet?> { set, _ -> if (set == null) null else synced(set, held) },
                )
            },
        )
        patcher.patch(
            StoreEmoji::class.java.getDeclaredMethod("onEmojiUsed", Emoji::class.java),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    // Not counted at all: neither 126.21's own count nor your account's.
                    if (isOptionOn(keepUsedOption)) {
                        param.result = null
                        return
                    }
                    countingEmoji.set(true)
                    (param.args[0] as? Emoji)?.uniqueId?.let { counted(it) }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    countingEmoji.set(false)
                }
            },
        )
        patcher.patch(
            StoreEmoji::class.java.getDeclaredMethod("onEmojiUsed", String::class.java),
            PreHook { call ->
                if (isOptionOn(keepUsedOption)) {
                    call.result = null
                    return@PreHook
                }
                if (countingEmoji.get() != true) (call.args[0] as? String)?.let { counted(it) }
            },
        )
        val favorite = PreHook { call ->
            val emoji = call.args[0] as? StoreMediaFavorites.FavoriteEmoji ?: return@PreHook
            val key = EmojiKeys.keyOf(emoji.emojiUniqueId) ?: return@PreHook
            val adding = call.method.name == "addFavorite"
            // Full: refused here and in 126.21's own favorites, so the Favorite button doesn't show a star that won't stay.
            if (adding && !FrecencyStore.canAddFavoriteEmoji(key)) {
                call.result = null
                Utils.showToast(
                    "You can have up to ${FrecencyStore.MAX_FAVORITE_EMOJIS} favorite emojis. Remove one to add another.",
                )
                return@PreHook
            }
            FrecencyStore.setFavoriteEmoji(key, adding)
        }
        for (name in arrayOf("addFavorite", "removeFavorite")) {
            patcher.patch(
                StoreMediaFavorites::class.java.getDeclaredMethod(name, StoreMediaFavorites.Favorite::class.java),
                favorite,
            )
        }
    }

    private fun counted(uniqueId: String) {
        try {
            EmojiKeys.keyOf(uniqueId)?.let { FrecencyStore.emojiUsed(it) }
        } catch (e: Throwable) {
            logger.warn("Couldn't count an emoji use: $e")
        }
    }

    /** [set] with your account's favorites and most used emojis, when they're loaded, and the recents [held]. */
    private fun synced(set: EmojiSet, held: Held<Emoji>): EmojiSet {
        val index = set.emojiIndex ?: return set
        val view = FrecencyStore.view
        return try {
            var favorites = set.favoriteEmoji
            var recents: List<Emoji> = set.recentEmojis ?: emptyList()
            if (view != null) {
                val synced = LinkedHashSet<Emoji>()
                for (key in view.favoriteEmojis) EmojiKeys.uniqueIdOf(key)?.let { id -> index[id]?.let { synced.add(it) } }
                favorites = synced
                val used = ArrayList<Emoji>()
                for (key in view.recentEmojis) EmojiKeys.uniqueIdOf(key)?.let { id -> index[id]?.let { used.add(it) } }
                if (used.isNotEmpty()) recents = used
            }
            EmojiSet(set.unicodeEmojis, set.customEmojis, index, held.pass(recents), favorites)
        } catch (e: Throwable) {
            logger.warn("Couldn't show synced emojis: $e")
            set
        }
    }

    /**
     * After your settings change: favorites that were only on this phone are saved to your account once per account,
     * then 126.21's own favorites are set to your account's, so the emoji sheet's Favorite button matches them.
     */
    private fun changed() {
        if (!started) return
        val view = FrecencyStore.view
        if (view != null) {
            try {
                syncFavoriteEmojis(view.favoriteEmojis)
            } catch (e: Throwable) {
                logger.error("Couldn't sync favorite emojis", e)
            }
            try {
                MediaFavorites.moveToAccount()
            } catch (e: Throwable) {
                logger.error("Couldn't move favorite pictures and videos to your account", e)
            }
        }
        for ((picker, state) in openGifPickers()) redraw(picker, state)
    }

    private fun syncFavoriteEmojis(favorites: List<String>) {
        val store = mediaFavorites() ?: return
        val meId = StoreStream.getUsers().me?.id ?: return
        val mergedKey = "frecents_merged_$meId"
        if (!settings.getBool(mergedKey, false)) {
            settings.setBool(mergedKey, true)
            var added = false
            var full = 0
            for (favorite in StoreMediaFavorites.`getFavorites$default`(store, null, 1, null)) {
                val emoji = favorite as? StoreMediaFavorites.FavoriteEmoji ?: continue
                val key = EmojiKeys.keyOf(emoji.emojiUniqueId) ?: continue
                if (key in favorites) continue
                // Each addition shows at once, so this counts the ones added just before.
                if (!FrecencyStore.canAddFavoriteEmoji(key)) {
                    full++
                    continue
                }
                FrecencyStore.setFavoriteEmoji(key, true)
                added = true
            }
            if (full > 0) {
                logger.warn("$full favorite emojis on this phone weren't added to your account: it's at Discord's limit of ${FrecencyStore.MAX_FAVORITE_EMOJIS}")
            }
            // The store shows the additions right away and calls back with them.
            if (added) return
        }
        if (favorites == mirrored) return
        mirrored = favorites
        val wanted = LinkedHashSet<StoreMediaFavorites.Favorite>()
        for (key in favorites) {
            val id = EmojiKeys.uniqueIdOf(key) ?: continue
            wanted.add(if (EmojiKeys.isSnowflake(id)) StoreMediaFavorites.Favorite.FavCustomEmoji(id) else StoreMediaFavorites.Favorite.FavUnicodeEmoji(id))
        }
        StoreStream.getDispatcherYesThisIsIntentional().schedule {
            @Suppress("UNCHECKED_CAST")
            val current = StoreMediaFavorites.`access$getFavorites$p`(store) as MutableSet<StoreMediaFavorites.Favorite>
            var different = false
            val iterator = current.iterator()
            while (iterator.hasNext()) {
                val each = iterator.next()
                if (each is StoreMediaFavorites.FavoriteEmoji && each !in wanted) {
                    iterator.remove()
                    different = true
                }
            }
            for (each in wanted) if (current.add(each)) different = true
            if (different) store.markChanged()
        }
    }

    /** `StoreStream.Companion.getMediaFavorites()` (the Companion field is read; see CLAUDE.md). */
    private fun mediaFavorites(): StoreMediaFavorites? = try {
        val companion = StoreStream::class.java.getField("Companion").get(null)!!
        companion.javaClass.getMethod("getMediaFavorites").invoke(companion) as StoreMediaFavorites
    } catch (e: Throwable) {
        logger.warn("Couldn't find Discord's favorites: $e")
        null
    }

    // endregion

    // region stickers

    private fun patchStickers() {
        patcher.patch(
            StoreStickers::class.java.getDeclaredMethod("observeFrequentlyUsedStickerIds"),
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val original = call.result as? Observable<List<Long>> ?: return@Hook
                val held = Held<Long>()
                call.result = Observable.j(
                    original,
                    FrecencyStore.changes,
                    Func2<List<Long>?, Long?, List<Long>?> { local, _ ->
                        val synced = FrecencyStore.view?.recentStickers
                        val fresh = if (synced != null && synced.isNotEmpty()) synced else local
                        if (fresh == null) null else held.pass(fresh)
                    },
                )
            },
        )
        patcher.patch(
            StoreStickers::class.java.getDeclaredMethod("onStickerUsed", Sticker::class.java),
            PreHook { call -> (call.args[0] as? Sticker)?.let { FrecencyStore.stickerUsed(it.id) } },
        )
    }

    // endregion

    // region GIF picker

    private fun patchGifPicker() {
        patcher.patch(
            handleGifCategories,
            PreHook { call ->
                val picker = call.thisObject as GifPickerViewModel
                val state = call.args[0] as? GifPickerViewModel.StoreState ?: return@PreHook
                gifPickers[picker] = state
                val gifs = FrecencyStore.view?.favoriteGifs
                if (gifs == null || gifs.isEmpty()) return@PreHook
                // Built here instead of by Discord, which always puts Trending first: Favorites comes before it.
                val items = ArrayList<GifCategoryItem>(state.gifCategories.size + 2)
                items.add(GifCategoryItem.Standard(ModelGifCategory(FAVORITES, shownPreview(gifs[0]))))
                val trending = state.trendingGifCategoryPreviewUrl
                if (trending != null && trending.isNotEmpty()) items.add(GifCategoryItem.Trending(trending))
                for (category in state.gifCategories) items.add(GifCategoryItem.Standard(category))
                picker.updateViewState(GifPickerViewModel.ViewState(items))
                call.result = null
            },
        )
        // The category's tile: a star before its name, like Trending's icon.
        patcher.patch(
            GifCategoryViewHolder::class.java.getDeclaredMethod(
                "configure",
                GifCategoryItem::class.java,
                kotlin.jvm.functions.Function1::class.java,
            ),
            Hook { call ->
                val item = call.args[0] as? GifCategoryItem.Standard ?: return@Hook
                if (item.gifCategory.categoryName != FAVORITES) return@Hook
                val root = (call.thisObject as GifCategoryViewHolder).itemView
                val icon = root.findViewById<ImageView>(Utils.getResId("gif_category_item_icon", "id")) ?: return@Hook
                val star = Utils.getResId("ic_emoji_picker_category_favorites_star", "drawable")
                if (star != 0) {
                    icon.setImageResource(star)
                    icon.visibility = View.VISIBLE
                }
            },
        )
        // Opening the category: its GIFs are the favorites matching its search box, not a search for its name.
        patcher.patch(
            StoreGifPicker::class.java.getDeclaredMethod("observeGifsForSearchQuery", String::class.java),
            PreHook { call ->
                if (call.args[0] != FAVORITES) return@PreHook
                call.result = Observable.j(
                    Observable.j(FrecencyStore.changes, pictures, Func2<Long?, Long?, Long?> { change, _ -> change }),
                    GifSearch.query,
                    Func2<Long?, String?, List<ModelGif>> { _, wanted ->
                        val out = ArrayList<ModelGif>()
                        for (gif in FrecencyStore.view?.favoriteGifs.orEmpty()) {
                            if (!GifSearch.matches(gif, wanted ?: "")) continue
                            val width = if (gif.width > 0) gif.width else DEFAULT_SIZE
                            val height = if (gif.height > 0) gif.height else DEFAULT_SIZE
                            out.add(ModelGif(shownPreview(gif), AttachmentLinks.current(gif.url, pictureReady), width, height))
                        }
                        out
                    },
                )
            },
        )
        // Holding a GIF in the picker opens a menu to favorite it (or remove it from your favorites) or copy its link, in
        // every category and search. Each bind only tags the tile with its GIF and sets the one shared listener.
        patcher.patch(
            GifViewHolder.Gif::class.java.getDeclaredMethod(
                "configure",
                GifAdapterItem.GifItem::class.java,
                Int::class.javaPrimitiveType,
                kotlin.jvm.functions.Function1::class.java,
            ),
            Hook { call ->
                val item = call.args[0] as? GifAdapterItem.GifItem ?: return@Hook
                val key = gifLinkTag
                if (key == 0) return@Hook
                val tile = (call.thisObject as GifViewHolder.Gif).itemView
                tile.setTag(key, item.gif)
                tile.setOnLongClickListener(holdForMenu)
                // A video whose still isn't made yet: Fresco would download all of it and then fail to draw it.
                val shown = item.gif.gifImageUrl ?: return@Hook
                if (GifMedia.needsStill(shown) && !VideoStills.hasFailed(shown)) {
                    tile.findViewById<SimpleDraweeView>(GifPickerImages.gifImageId)?.controller = null
                }
            },
        )
        // The category's screen gets a search box under its title. The box starts empty, so the query does too.
        patcher.patch(
            WidgetGifCategory::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                val screen = call.thisObject as WidgetGifCategory
                val item = screen.arguments?.getSerializable(WidgetGifCategory.ARG_GIF_CATEGORY_ITEM) as? GifCategoryItem.Standard
                if (item?.gifCategory?.categoryName != FAVORITES) return@Hook
                GifSearch.reset()
                try {
                    val list = (call.args[0] as View).findViewById<RecyclerView>(Utils.getResId("gif_category_gif_recycler", "id"))
                    if (list != null) GifGridLayout.use(list)
                } catch (e: Throwable) {
                    logger.error("Couldn't give the favorite GIFs their fixed places", e)
                }
                try {
                    val title = (call.args[0] as View).findViewById<View>(Utils.getResId("gif_category_title", "id")) ?: return@Hook
                    GifSearch.addBox(title)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the favorite GIF search box", e)
                }
            },
        )
    }

    /**
     * A view tag key for a picker tile's GIF. Android only takes resource ids as keys: this is the id of a view on
     * Discord's Nitro page, never a GIF tile.
     */
    private val gifLinkTag by lazy { Utils.getResId("view_premium_marketing_learn_more", "id") }

    /**
     * Shared by every tile (it holds no view): holding a GIF opens a menu to favorite it (or remove it when it's one
     * already, under any of the links clients save one GIF with) or to copy its link.
     */
    private val holdForMenu = View.OnLongClickListener { tile ->
        val model = tile.getTag(gifLinkTag) as? ModelGif ?: return@OnLongClickListener false
        val activity = activityOf(tile) ?: return@OnLongClickListener false
        val held = GifMedia.fromPicker(model.tenorGifUrl ?: "", model.gifImageUrl ?: "", model.width, model.height)
        val saved = savedFavorite(held)
        val link = model.tenorGifUrl ?: model.gifImageUrl ?: ""
        SelectDialog().apply {
            items = arrayOf(if (saved != null) "Remove from favorites" else "Add to favorites", "Copy link")
            onResultListener = { which ->
                if (which == 0) toggleFavorite(held) else copyLink(link)
            }
        }.show(activity.supportFragmentManager, "FavoriteGifMenu")
        true
    }

    /** The saved favorite that's [gif], or null. */
    private fun savedFavorite(gif: FavoriteGif): FavoriteGif? {
        for (each in FrecencyStore.view?.favoriteGifs.orEmpty()) {
            if (GifMedia.sameGif(each.url, each.src, gif)) return each
        }
        return null
    }

    /** Looked up again on the tap, in case favorites changed while the menu was open. */
    private fun toggleFavorite(held: FavoriteGif) {
        if (FrecencyStore.view == null) {
            Utils.showToast("Your favorite GIFs haven't loaded yet")
            return
        }
        val saved = savedFavorite(held)
        if (saved != null) {
            FrecencyStore.setFavoriteGif(saved, false)
            Utils.showToast("Removed from favorite GIFs")
        } else {
            FrecencyStore.setFavoriteGif(held, true)
            Utils.showToast("Added to favorite GIFs")
        }
    }

    private fun copyLink(link: String) {
        if (link.isEmpty()) {
            Utils.showToast("This GIF has no link")
            return
        }
        Utils.setClipboard("GIF link", link)
        CopiedMessage.show("Link copied")
    }

    /** The activity the tile is in (not `Utils.appActivity`, which can be a closed screen; see CLAUDE.md). */
    private fun activityOf(view: View): FragmentActivity? {
        var context: Context? = view.context
        while (context is ContextWrapper && context !is FragmentActivity) context = context.baseContext
        return context as? FragmentActivity ?: Utils.appActivity
    }

    /**
     * What the picker draws for [gif]: its picture, or for a video with no picture version (Klipy's) or an AVIF
     * picture, a still of its first frame once [VideoStills] has made one (the picker is redrawn then).
     */
    private fun shownPreview(gif: FavoriteGif): String {
        // A favorite that's a Discord attachment has a signed link that expires: it's refreshed first.
        val fresh = AttachmentLinks.current(GifMedia.previewOf(gif), pictureReady)
        val preview = GifMedia.tileVersion(fresh, gif.width, gif.height)
        if (GifMedia.isPicture(preview) || preview.endsWith("&format=webp")) return preview
        return VideoStills.stillOf(preview, pictureReady) ?: preview
    }

    /** Ticks when stills or fresh links came for favorites, for the open Favorites category to combine with. */
    private val pictures: BehaviorSubject<Long> = BehaviorSubject.l0(0L)
    private val picturesQueued = AtomicBoolean()

    /**
     * Shows new pictures in the GIF picker only, together once a second: each one used to redraw the emoji and sticker
     * pickers too, and with many favorite videos they come one after another.
     */
    private val pictureReady: () -> Unit = {
        if (picturesQueued.compareAndSet(false, true)) Utils.mainThread.postDelayed({ showPictures() }, PICTURES_DELAY_MS)
    }

    private fun showPictures() {
        picturesQueued.set(false)
        if (!started) return
        // The category's list is built on the thread that ticks.
        Utils.threadPool.execute { synchronized(pictures) { pictures.onNext((pictures.n0() ?: 0L) + 1) } }
        for ((picker, state) in openGifPickers()) redraw(picker, state)
    }

    private fun redraw(picker: GifPickerViewModel, state: GifPickerViewModel.StoreState) {
        try {
            handleGifCategories.invoke(picker, state)
        } catch (e: Throwable) {
            logger.warn("Couldn't redraw the GIF picker: $e")
        }
    }

    // endregion

    private companion object {
        /** The Favorites category's name: a zero-width space keeps it apart from a real search for "Favorites". */
        const val FAVORITES = "Favorites​"
        const val DEFAULT_SIZE = 200
        const val PICTURES_DELAY_MS = 1000L
    }
}
