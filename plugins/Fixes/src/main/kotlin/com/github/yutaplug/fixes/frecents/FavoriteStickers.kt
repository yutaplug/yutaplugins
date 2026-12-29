package com.github.yutaplug.fixes.frecents

import android.content.Context
import android.content.ContextWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.sticker.Sticker
import com.discord.api.sticker.StickerType
import com.discord.stores.StoreStream
import com.discord.utilities.mg_recycler.MGRecyclerDataPayload
import com.discord.utilities.stickers.StickerUtils
import com.discord.views.sticker.StickerView
import com.discord.widgets.chat.input.sticker.HeaderItem
import com.discord.widgets.chat.input.sticker.HeaderType
import com.discord.widgets.chat.input.sticker.OwnedHeaderViewHolder
import com.discord.widgets.chat.input.sticker.StickerCategoryAdapter
import com.discord.widgets.chat.input.sticker.StickerCategoryItem
import com.discord.widgets.chat.input.sticker.StickerCategoryViewHolder
import com.discord.widgets.chat.input.sticker.StickerItem
import com.discord.widgets.chat.input.sticker.StickerPickerViewModel
import com.discord.widgets.chat.input.sticker.WidgetStickerAdapter
import com.discord.widgets.chat.input.sticker.WidgetStickerPicker
import com.discord.widgets.stickers.GuildStickerSheetViewModel
import com.discord.widgets.stickers.StickerSheetViewModel
import com.discord.widgets.stickers.WidgetGuildStickerSheet
import com.discord.widgets.stickers.WidgetStickerSheet
import com.github.yutaplug.fixes.FixPatcher
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Your account's favorite stickers ([FrecencyStore]), part of the Synced favorites and recents fix:
 *
 * - The sticker picker starts with a Favorites section, with a star before the other categories at the bottom.
 * - The sheet of a sticker tapped in the chat has the emoji sheet's own "Add to Favorites" button. Holding a sticker
 *   in the picker opens that sheet too.
 *
 * Discord's picker only knows its own kinds of sections, and on the phone their classes can't be extended. So the
 * section and its category are Discord's "Frequently Used" ones with another key and id, told apart by those.
 */
internal class FavoriteStickers(private val patcher: FixPatcher, private val logger: Logger) {
    @Volatile private var running = false

    /** The header's type: a second "Frequently Used" one, recognized because it isn't Discord's only instance. */
    private val headerType: HeaderType by lazy {
        HeaderType.Recent::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
    }

    private val headerKey by lazy { HeaderItem::class.java.getDeclaredField("key").apply { isAccessible = true } }
    private val categoryKey by lazy {
        StickerCategoryItem.RecentItem::class.java.getDeclaredField("key").apply { isAccessible = true }
    }
    private val categoryId by lazy {
        StickerCategoryItem::class.java.getDeclaredField("categoryId").apply { isAccessible = true }
    }

    /** A view tag key (it has to be a resource id): a view of Discord's Nitro page, never one in the picker. */
    private val tagKey by lazy { Utils.getResId("view_premium_marketing_learn_more", "id") }
    private val stickerViewId by lazy { Utils.getResId("sticker_picker_sticker", "id") }

    /** A sticker's two views, only one of them shown: PNGs, APNGs and GIFs in the first, Lottie ones in the second. */
    private val pictureIds by lazy {
        intArrayOf(Utils.getResId("sticker_view_imageview", "id"), Utils.getResId("sticker_view_lottie", "id"))
    }
    private val categoryListId by lazy { Utils.getResId("sticker_picker_category_recycler", "id") }

    fun start() {
        running = true
        patchList()
        patchHeader()
        patchCategories()
        patchHold()
        patchSheets()
    }

    fun stop() {
        running = false
    }

    // region picker

    /**
     * Discord makes the categories from the finished list right before showing both, so the favorites are put in front
     * of that same list here, and every category's place in it moves by as many rows.
     */
    private fun patchList() {
        patcher.patch(
            StickerPickerViewModel::class.java.getDeclaredMethod(
                "createCategoryItems",
                StickerPickerViewModel.StoreState.Loaded::class.java,
                List::class.java,
                List::class.java,
            ),
            Hook { call ->
                try {
                    val state = call.args[0] as StickerPickerViewModel.StoreState.Loaded
                    val favorites = rowsOf(state)
                    if (favorites.isEmpty()) return@Hook
                    @Suppress("UNCHECKED_CAST")
                    val categories = withFavorites(call.result as List<StickerCategoryItem>, favorites.size, state)
                    @Suppress("UNCHECKED_CAST")
                    (call.args[1] as MutableList<MGRecyclerDataPayload>).addAll(0, favorites)
                    call.result = categories
                } catch (e: Throwable) {
                    logger.error("Couldn't add your favorite stickers to the picker", e)
                }
            },
        )
    }

    /** The Favorites header and stickers: the ones that can be used here and match the search, or nothing. */
    private fun rowsOf(state: StickerPickerViewModel.StoreState.Loaded): List<MGRecyclerDataPayload> {
        val out = ArrayList<MGRecyclerDataPayload>()
        val ids = FrecencyStore.view?.favoriteStickers ?: return out
        if (ids.isEmpty()) return out
        val locale = Locale.getDefault()
        val wanted = state.searchInputStringUpper.toLowerCase(locale)
        for (id in ids) {
            val sticker = find(state, id) ?: continue
            if (
                wanted.isNotEmpty() &&
                !sticker.h().toLowerCase(locale).contains(wanted) &&
                !sticker.j().toLowerCase(locale).contains(wanted)
            ) {
                continue
            }
            val sendability = StickerUtils.INSTANCE.getStickerSendability(
                sticker,
                state.meUser,
                state.currentChannel,
                state.currentChannelPermissions,
            )
            if (sendability == StickerUtils.StickerSendability.NONSENDABLE) continue
            if (out.isEmpty()) out.add(HeaderItem(headerType).also { headerKey.set(it, KEY) })
            out.add(StickerItem(sticker, state.stickerAnimationSettings, StickerItem.Mode.OWNED, sendability))
        }
        return out
    }

    /** A sticker of one of your servers or of a Nitro pack. */
    private fun find(state: StickerPickerViewModel.StoreState.Loaded, id: Long): Sticker? {
        for (stickers in state.guildStickers.values) stickers[id]?.let { return it }
        for (pack in state.enabledStickerPacks) for (sticker in pack.stickers) if (sticker.id == id) return sticker
        return null
    }

    private fun withFavorites(
        categories: List<StickerCategoryItem>,
        rows: Int,
        state: StickerPickerViewModel.StoreState.Loaded,
    ): List<StickerCategoryItem> {
        // Discord shows none at all while it has no sticker packs.
        if (categories.isEmpty()) return categories
        val out = ArrayList<StickerCategoryItem>(categories.size + 1)
        val favorites = StickerCategoryItem.RecentItem(state.selectedCategoryId == FAVORITES_ID, Pair(0, rows))
        categoryKey.set(favorites, KEY)
        categoryId.setLong(favorites, FAVORITES_ID)
        out.add(favorites)
        for (category in categories) {
            val old = category.categoryRange
            val range = Pair(old.first + rows, old.second + rows)
            out.add(
                when (category) {
                    is StickerCategoryItem.RecentItem -> StickerCategoryItem.RecentItem(category.isSelected, range)
                    is StickerCategoryItem.GuildItem ->
                        StickerCategoryItem.GuildItem(category.guild, category.stickers, range, category.isSelected)
                    is StickerCategoryItem.PackItem -> StickerCategoryItem.PackItem(category.pack, range, category.isSelected)
                    else -> category
                },
            )
        }
        return out
    }

    private fun patchHeader() {
        patcher.patch(
            OwnedHeaderViewHolder::class.java.getDeclaredMethod(
                "onConfigure",
                Int::class.javaPrimitiveType,
                MGRecyclerDataPayload::class.java,
            ),
            Hook { call ->
                val type = (call.args[1] as? HeaderItem)?.headerType
                if (type !is HeaderType.Recent || type === HeaderType.Recent.INSTANCE) return@Hook
                val title = (call.thisObject as OwnedHeaderViewHolder).itemView as? TextView ?: return@Hook
                title.text = favoritesTitle(title.context)
                title.contentDescription = title.text
            },
        )
    }

    private fun patchCategories() {
        // Both are the same kind of category to Discord, which gives them one id: the row's ids have to differ.
        patcher.patch(
            StickerCategoryAdapter::class.java.getDeclaredMethod("getItemId", Int::class.javaPrimitiveType),
            Hook { call ->
                if (call.result != StickerPickerViewModel.RECENT_SELECTED_ID) return@Hook
                val item = itemsOf(call.thisObject as StickerCategoryAdapter).getOrNull(call.args[0] as Int)
                if (isFavorites(item)) call.result = FAVORITES_ID
            },
        )
        patcher.patch(
            StickerCategoryAdapter::class.java.getDeclaredMethod(
                "onBindViewHolder",
                StickerCategoryViewHolder::class.java,
                Int::class.javaPrimitiveType,
            ),
            Hook { call ->
                val row = (call.args[0] as? StickerCategoryViewHolder.Recent)?.itemView as? ViewGroup ?: return@Hook
                val items = itemsOf(call.thisObject as StickerCategoryAdapter)
                val item = items.getOrNull(call.args[1] as Int) ?: return@Hook
                val favorites = isFavorites(item)
                // A row can be reused for the other one, so the icon is set for both.
                // Modern emoji panel puts a circle behind it.
                (row.getChildAt(0) as? ImageView ?: row.getChildAt(1) as? ImageView)?.let { icon ->
                    icon.setImageResource(
                        Utils.getResId(if (favorites) "ic_emoji_picker_category_favorites_star" else "ic_recent_24dp", "drawable"),
                    )
                    icon.contentDescription =
                        if (favorites) favoritesTitle(row.context) else row.context.getString(Utils.getResId("sticker_category_recent", "string"))
                }
                // Discord's own tap goes to the top of the list, which is right without favorites there.
                if (favorites || isFavorites(items.getOrNull(0))) row.setOnClickListener { open(it, item) }
            },
        )
        patcher.patch(
            WidgetStickerPicker::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                val picker = call.thisObject as WidgetStickerPicker
                categoryList(picker)?.setTag(tagKey, WeakReference(picker))
            },
        )
        // Opening the picker marks Frequently Used and shows the top, which is Favorites now.
        patcher.patch(
            WidgetStickerPicker::class.java.getDeclaredMethod("isShown", Boolean::class.javaPrimitiveType),
            Hook { call ->
                val picker = call.thisObject as WidgetStickerPicker
                val adapter = categoryList(picker)?.adapter as? StickerCategoryAdapter ?: return@Hook
                if (isFavorites(itemsOf(adapter).getOrNull(0))) picker.selectCategoryById(FAVORITES_ID)
            },
        )
    }

    private fun categoryList(picker: Fragment): RecyclerView? = picker.view?.findViewById(categoryListId)

    @Suppress("UNCHECKED_CAST")
    private fun itemsOf(adapter: StickerCategoryAdapter) =
        StickerCategoryAdapter.`access$getItems$p`(adapter) as List<StickerCategoryItem>

    private fun isFavorites(item: StickerCategoryItem?) = item != null && item.categoryId == FAVORITES_ID

    /** Marks a tapped category and scrolls the stickers to it. */
    private fun open(row: View, item: StickerCategoryItem) {
        val picker = ((row.parent as? View)?.getTag(tagKey) as? WeakReference<*>)?.get() as? WidgetStickerPicker ?: return
        picker.selectCategoryById(item.categoryId)
        val list = picker.view?.findViewById<RecyclerView>(Utils.getResId("chat_input_sticker_picker_recycler", "id")) ?: return
        (list.adapter as? WidgetStickerAdapter)?.scrollToPosition(item.categoryRange.first)
    }

    /**
     * Holding a sticker opens its sheet. The picker sets a sticker's tap right after drawing it, and the GIF sticker
     * animation fix changes what holding does while it's drawn, so this has to come with the tap. Each time only tags
     * the picture with its sticker and sets the shared listener.
     */
    private fun patchHold() {
        patcher.patch(
            StickerView::class.java.getDeclaredMethod("setOnClickListener", View.OnClickListener::class.java),
            Hook { call ->
                val view = call.thisObject as StickerView
                if (view.id != stickerViewId) return@Hook
                val sticker = view.k as? Sticker ?: return@Hook
                // Discord puts the tap on the picture inside, which takes the touch: the hold goes on it too.
                for (id in pictureIds) {
                    val picture = view.findViewById<View>(id) ?: continue
                    picture.setTag(tagKey, sticker)
                    picture.setOnLongClickListener(holdForSheet)
                }
            },
        )
    }

    private val holdForSheet = View.OnLongClickListener { view ->
        val sticker = view.getTag(tagKey) as? Sticker
        val manager = activityOf(view)?.supportFragmentManager
        if (!running || sticker == null || manager == null) return@OnLongClickListener false
        if (sticker.k() == StickerType.GUILD) {
            WidgetGuildStickerSheet.show(manager, sticker)
        } else {
            WidgetStickerSheet.show(manager, sticker, StoreStream.getChannelsSelected().id)
        }
        true
    }

    private fun activityOf(view: View): FragmentActivity? {
        var context: Context? = view.context
        while (context is ContextWrapper && context !is FragmentActivity) context = context.baseContext
        return context as? FragmentActivity
    }

    // endregion

    // region sticker sheets

    private fun patchSheets() {
        patcher.patch(
            WidgetGuildStickerSheet::class.java
                .getDeclaredMethod("configureUI", GuildStickerSheetViewModel.ViewState.Loaded::class.java),
            Hook { call ->
                val sticker = (call.args[0] as GuildStickerSheetViewModel.ViewState.Loaded).component1()
                addButton(call.thisObject as Fragment, sticker, "guild_sticker_sheet_button_container")
            },
        )
        patcher.patch(
            WidgetStickerSheet::class.java.getDeclaredMethod("configureUI", StickerSheetViewModel.ViewState::class.java),
            Hook { call ->
                val sticker = (call.args[0] as StickerSheetViewModel.ViewState).component2()
                addButton(call.thisObject as Fragment, sticker, "sticker_sheet_view_limited_container")
            },
        )
    }

    /** The emoji sheet's own favorite buttons, under the view named [after] in the sticker's sheet. */
    private fun addButton(sheet: Fragment, sticker: Sticker, after: String) {
        try {
            val above = sheet.view?.findViewById<View>(Utils.getResId(after, "id")) ?: return
            val column = above.parent as? LinearLayout ?: return
            val boxId = Utils.getResId("favorite_container", "id")
            val box = column.findViewById<View>(boxId) ?: run {
                val emojiSheet = LayoutInflater.from(column.context)
                    .inflate(Utils.getResId("widget_emoji_sheet", "layout"), null, false)
                val taken = emojiSheet.findViewById<View>(boxId)
                (taken.parent as ViewGroup).removeView(taken)
                column.addView(taken, column.indexOfChild(above) + 1)
                taken
            }
            box.visibility = View.VISIBLE
            val add = box.findViewById<View>(Utils.getResId("favorite_add_button", "id"))
            val remove = box.findViewById<View>(Utils.getResId("favorite_remove_button", "id"))
            val show = {
                val favorite = FrecencyStore.isFavoriteSticker(sticker.id)
                add.visibility = if (favorite) View.GONE else View.VISIBLE
                remove.visibility = if (favorite) View.VISIBLE else View.GONE
            }
            add.setOnClickListener {
                set(sticker.id, true)
                show()
            }
            remove.setOnClickListener {
                set(sticker.id, false)
                show()
            }
            show()
        } catch (e: Throwable) {
            logger.error("Couldn't add the favorite button to a sticker's sheet", e)
        }
    }

    private fun set(id: Long, favorite: Boolean) {
        if (!running || FrecencyStore.view == null) {
            Utils.showToast("Your favorite stickers haven't loaded yet")
        } else if (favorite && !FrecencyStore.canAddFavoriteSticker()) {
            Utils.showToast(
                "You can have up to ${FrecencyStore.MAX_FAVORITE_STICKERS} favorite stickers. Remove one to add another.",
            )
        } else {
            FrecencyStore.setFavoriteSticker(id, favorite)
        }
    }

    // endregion

    /** "Favorites", in Discord's language. */
    private fun favoritesTitle(context: Context): CharSequence =
        context.getString(Utils.getResId("category_favorite", "string"))

    private companion object {
        const val KEY = "favorites"

        /** The Favorites category's id. Discord's Frequently Used is -1, and the others are servers' and packs' ids. */
        const val FAVORITES_ID = -2L
    }
}
