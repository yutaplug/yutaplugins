package com.github.yutaplug.fixes.frecents

import android.content.Context
import android.view.View
import android.widget.ImageView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.sticker.Sticker
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.EmojiSet
import com.discord.models.gifpicker.dto.ModelGif
import com.discord.models.gifpicker.domain.ModelGifCategory
import com.discord.stores.StoreEmoji
import com.discord.stores.StoreGifPicker
import com.discord.stores.StoreMediaFavorites
import com.discord.stores.StoreStickers
import com.discord.stores.StoreStream
import com.discord.widgets.chat.input.gifpicker.GifCategoryItem
import com.discord.widgets.chat.input.gifpicker.GifCategoryViewHolder
import com.discord.widgets.chat.input.gifpicker.GifPickerViewModel
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook
import rx.Observable
import rx.functions.Func2
import java.util.WeakHashMap

/**
 * Favorites and recents from newer Discord, synced with your account ([FrecencyStore]) instead of kept on the phone:
 *
 * - Emoji picker: Favorites and Frequently Used are your account's, in Discord's order. Favoriting an emoji in 126.21's
 *   emoji sheet (tap an emoji in a message) saves it to your account, and emojis you use count for your recents.
 * - Sticker picker: Recent stickers are your account's, and stickers you send count for them.
 * - GIF picker: a Favorites category comes first, with your favorite GIFs, newest first.
 * - A GIF opened in the chat (the fullscreen viewer) has a star in its top bar to favorite or unfavorite it.
 *
 * 126.21's own lists stay as they are underneath: with the fix off, or before your settings load, the pickers show them.
 */
internal class FrecentsFix :
    Fix(
        "Frecents",
        "Synced favorites and recents",
        "Your favorite emojis and GIFs and your most used emojis and stickers come from your Discord account, like " +
            "on newer Discord and desktop, and what you use or favorite here is saved there too. The GIF picker gets " +
            "a Favorites category, and a GIF opened in the chat has a star in the top bar to favorite it.",
    ) {
    /** Set while `onEmojiUsed(Emoji)` runs, so its call to `onEmojiUsed(String)` doesn't count the use twice. */
    private val countingEmoji = ThreadLocal<Boolean>()

    /** Open GIF pickers and the categories they were last given, to redraw them when favorites change. */
    private val gifPickers = WeakHashMap<GifPickerViewModel, GifPickerViewModel.StoreState>()

    /** The favorite emojis last copied into 126.21's own favorites. */
    private var mirrored: List<String>? = null

    private val onChange: () -> Unit = { changed() }

    private val handleGifCategories by lazy {
        GifPickerViewModel::class.java
            .getDeclaredMethod("handleStoreState", GifPickerViewModel.StoreState::class.java)
            .apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patchEmojis()
        patchStickers()
        patchGifPicker()
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                try {
                    GifStar.add(call.thisObject as WidgetMedia, resources)
                } catch (e: Throwable) {
                    logger.error("Couldn't add the favorite star to the media viewer", e)
                }
            },
        )
        FrecencyStore.addListener(onChange)
        FrecencyStore.start()
    }

    override fun stop(context: Context) {
        FrecencyStore.removeListener(onChange)
        FrecencyStore.stop()
        mirrored = null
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
        patcher.patch(
            StoreEmoji::class.java.getDeclaredMethod(
                "getEmojiSet",
                StoreEmoji.EmojiContext::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            ),
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val original = call.result as? Observable<EmojiSet> ?: return@Hook
                call.result = Observable.j(
                    original,
                    FrecencyStore.changes,
                    Func2<EmojiSet?, Long?, EmojiSet?> { set, _ -> if (set == null) null else synced(set) },
                )
            },
        )
        patcher.patch(
            StoreEmoji::class.java.getDeclaredMethod("onEmojiUsed", Emoji::class.java),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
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
                if (countingEmoji.get() != true) (call.args[0] as? String)?.let { counted(it) }
            },
        )
        val favorite = PreHook { call ->
            val emoji = call.args[0] as? StoreMediaFavorites.FavoriteEmoji ?: return@PreHook
            val key = EmojiKeys.keyOf(emoji.emojiUniqueId) ?: return@PreHook
            FrecencyStore.setFavoriteEmoji(key, call.method.name == "addFavorite")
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

    /** [set] with your account's favorites and most used emojis, when they're loaded. */
    private fun synced(set: EmojiSet): EmojiSet {
        val view = FrecencyStore.view ?: return set
        val index = set.emojiIndex ?: return set
        return try {
            val favorites = LinkedHashSet<Emoji>()
            for (key in view.favoriteEmojis) EmojiKeys.uniqueIdOf(key)?.let { id -> index[id]?.let { favorites.add(it) } }
            val recents = ArrayList<Emoji>()
            for (key in view.recentEmojis) EmojiKeys.uniqueIdOf(key)?.let { id -> index[id]?.let { recents.add(it) } }
            EmojiSet(set.unicodeEmojis, set.customEmojis, index, if (recents.isEmpty()) set.recentEmojis else recents, favorites)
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
            for (favorite in StoreMediaFavorites.`getFavorites$default`(store, null, 1, null)) {
                val emoji = favorite as? StoreMediaFavorites.FavoriteEmoji ?: continue
                val key = EmojiKeys.keyOf(emoji.emojiUniqueId) ?: continue
                if (key !in favorites) {
                    FrecencyStore.setFavoriteEmoji(key, true)
                    added = true
                }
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
                call.result = Observable.j(
                    original,
                    FrecencyStore.changes,
                    Func2<List<Long>?, Long?, List<Long>?> { local, _ ->
                        val synced = FrecencyStore.view?.recentStickers
                        if (synced != null && synced.isNotEmpty()) synced else local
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
                items.add(GifCategoryItem.Standard(ModelGifCategory(FAVORITES, GifMedia.previewOf(gifs[0]))))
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
        // Opening the category: its GIFs are the favorites, not a search for its name.
        patcher.patch(
            StoreGifPicker::class.java.getDeclaredMethod("observeGifsForSearchQuery", String::class.java),
            PreHook { call ->
                if (call.args[0] != FAVORITES) return@PreHook
                call.result = FrecencyStore.changes.G<List<ModelGif>> { _ ->
                    val out = ArrayList<ModelGif>()
                    for (gif in FrecencyStore.view?.favoriteGifs.orEmpty()) {
                        val width = if (gif.width > 0) gif.width else DEFAULT_SIZE
                        val height = if (gif.height > 0) gif.height else DEFAULT_SIZE
                        out.add(ModelGif(GifMedia.previewOf(gif), gif.url, width, height))
                    }
                    out
                }
            },
        )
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
    }
}
