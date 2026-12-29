package com.github.yutaplug.fixes.anyemoji

import android.content.Context
import android.os.Bundle
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.EmojiSet
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.stores.StoreMediaFavorites
import com.discord.stores.StoreStream
import com.discord.utilities.textprocessing.node.EmojiNode
import com.discord.widgets.chat.MessageManager
import com.discord.widgets.chat.input.emoji.EmojiPickerViewModel
import com.discord.widgets.chat.input.emoji.WidgetEmojiPickerSheet
import com.discord.widgets.emoji.EmojiSheetViewModel
import com.discord.widgets.forums.ForumPostCreateManager
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.fakenitro.FakeEmojisFix
import com.github.yutaplug.fixes.fakenitro.Sending
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Locale
import java.util.WeakHashMap

/**
 * Emojis of servers you're not in can be favorites. Discord hides the button for them, and leaves such favorites out
 * of the picker, since it only knows them by id. So their names are kept here, and the chat box's picker and
 * suggestions get them added. They're sent as a link to their picture, like Fake emojis does. The reaction and status
 * pickers are left alone: a link can't be used there.
 */
internal class AnyEmojiFavoritesFix(private val fakeEmojis: FakeEmojisFix) :
    Fix(
        "AnyEmojiFavorites",
        "Favorite any emoji",
        "Tap an emoji in a message to add it to your favorites, also when you're not in its server. You can then pick " +
            "it in the chat box. It's sent as a link to the emoji's picture, which looks like a normal emoji to you " +
            "with \"Fake emojis\" on. Doesn't work for reactions.",
    ) {
    /** Names of emojis that were made favorites, by id. */
    @Volatile private var kept: Map<Long, OutsideEmoji> = emptyMap()

    /** The emoji whose menu was last shown. */
    private var shown: EmojiNode.EmojiIdAndType.Custom? = null

    /** The last lists the pickers were given, as Discord made them, to make them again with other favorites. */
    private val states = WeakHashMap<EmojiPickerViewModel, EmojiPickerViewModel.StoreState.Emoji>()

    /** Whether the picker sheet that's open was opened from the chat box (searching), not to react. */
    private var sheetIsForChat = false

    /** The names in the last list of emojis that was looked at: the picker asks again for every letter searched. */
    private var lastNames: Pair<WeakReference<EmojiSet>, Set<String>>? = null

    private val handleState by lazy {
        EmojiPickerViewModel::class.java.declaredMethods.first { it.name == "handleStoreState" }.apply { isAccessible = true }
    }

    private val favorites by lazy {
        val companion = StoreStream::class.java.getField("Companion").get(null)!!
        companion.javaClass.getMethod("getMediaFavorites").invoke(companion) as StoreMediaFavorites
    }

    override fun start(context: Context) {
        val read = LinkedHashMap<Long, OutsideEmoji>()
        for (emoji in OutsideEmojis.read(settings.getString(KEPT, ""))) read[emoji.id] = emoji
        kept = read
        patchMenu()
        patchPickers()
        patchSuggestions()
        patchText(Sending.send, 0)
        patchText(MessageManager::class.java.declaredMethods.first { it.name == "editMessage" }, 2)
        patchText(ForumPostCreateManager::class.java.declaredMethods.first { it.name == "createForumPostWithMessage" }, 4)
    }

    override fun stop(context: Context) {
        kept = emptyMap()
        shown = null
        lastNames = null
        sheetIsForChat = false
        // Runs after the hooks are gone, so the pickers get Discord's own lists back.
        val open = ArrayList(states.entries)
        states.clear()
        Utils.mainThread.post { for (entry in open) redraw(entry.key ?: continue, entry.value) }
    }

    // region favoriting

    private fun patchMenu() {
        patcher.patch(
            callOf("com.discord.widgets.emoji.WidgetEmojiSheet\$bindSubscriptions\$1", "invoke", 1),
            PreHook { call ->
                val state = call.args[0] as? EmojiSheetViewModel.ViewState.EmojiCustom ?: return@PreHook
                shown = state.emojiCustom
                if (state.canFavorite) return@PreHook
                call.args[0] = EmojiSheetViewModel.ViewState.EmojiCustom(
                    state.emojiCustom,
                    state.emojiGuildInfo,
                    state.isUserPremium,
                    state.isCurrentGuild,
                    true,
                    state.isFavorite,
                )
            },
        )
        val changed = Hook { call ->
            val id = (call.args[0] as? StoreMediaFavorites.Favorite.FavCustomEmoji)?.emojiUniqueId?.toLongOrNull() ?: return@Hook
            if (call.method.name == "addFavorite") keep(id)
            // The change is made on Discord's own thread, a moment from now.
            if (kept.containsKey(id)) Utils.mainThread.postDelayed({ redrawAll() }, SETTLE_MS)
        }
        for (name in arrayOf("addFavorite", "removeFavorite")) {
            patcher.patch(StoreMediaFavorites::class.java.getDeclaredMethod(name, StoreMediaFavorites.Favorite::class.java), changed)
        }
    }

    private fun keep(id: Long) {
        val emoji = shown ?: return
        if (emoji.id != id || kept.containsKey(id) || Sending.emoji(id) != null) return
        val more = LinkedHashMap(kept)
        // Names of what's no longer a favorite go once there are many.
        if (more.size >= MAX_KEPT) {
            val wanted = favoriteIds()
            more.keys.retainAll { it in wanted }
        }
        more[id] = OutsideEmoji(id, emoji.name, emoji.isAnimated)
        kept = more
        settings.setString(KEPT, OutsideEmojis.write(more.values))
    }

    private fun favoriteIds(): Set<Long> {
        val ids = HashSet<Long>()
        for (favorite in StoreMediaFavorites.`getFavorites$default`(favorites, null, 1, null)) {
            (favorite as? StoreMediaFavorites.Favorite.FavCustomEmoji)?.emojiUniqueId?.toLongOrNull()?.let { ids.add(it) }
        }
        return ids
    }

    /** The favorites Discord doesn't know. One whose server you joined since is Discord's own again. */
    private fun outside(): List<OutsideEmoji> {
        val known = kept
        if (known.isEmpty()) return emptyList()
        val wanted = favoriteIds()
        return known.values.filter { it.id in wanted && Sending.emoji(it.id) == null }
    }

    // endregion

    // region choosing

    private fun patchPickers() {
        // First, as other fixes change the list, and last, as Fake emojis keeps the list it's given for reactions too.
        patcher.patch(
            handleState,
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    states[call.thisObject as EmojiPickerViewModel] = call.args[0] as? EmojiPickerViewModel.StoreState.Emoji ?: return
                }
            },
        )
        patcher.patch(
            handleState,
            object : XC_MethodHook(PRIORITY_LOWEST - 1) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val state = call.args[0] as? EmojiPickerViewModel.StoreState.Emoji ?: return
                    if (call.thisObject !is EmojiPickerViewModel.Inline && !sheetIsForChat) return
                    try {
                        call.args[0] = withOutside(state)
                    } catch (e: Throwable) {
                        logger.error("Couldn't add favorites to the emoji picker", e)
                    }
                }
            },
        )
        // Every picker sheet of a screen shares one view model, so its list is made again when the next sheet is for
        // something else.
        patcher.patch(
            WidgetEmojiPickerSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            PreHook { call ->
                val forChat = fakeEmojis.isForChat(call.thisObject as WidgetEmojiPickerSheet)
                if (forChat == sheetIsForChat) return@PreHook
                sheetIsForChat = forChat
                if (kept.isNotEmpty()) redrawAll()
            },
        )
    }

    private fun withOutside(state: EmojiPickerViewModel.StoreState.Emoji): EmojiPickerViewModel.StoreState.Emoji {
        val more = outside()
        if (more.isEmpty()) return state
        val all = LinkedHashSet<Emoji>(state.favoriteEmoji)
        all.addAll(emojisOf(more, state.emojiSet))
        return EmojiPickerViewModel.StoreState.Emoji(
            state.emojiSet,
            state.emojiContext,
            state.allGuilds,
            state.searchInputStringUpper,
            state.allowEmojisToAnimate,
            state.selectedCategoryItemId,
            all,
        )
    }

    private fun patchSuggestions() {
        // Highest: "Emojis with the same name" replaces this one.
        patcher.patch(
            callOf(
                "com.discord.widgets.chat.input.autocomplete.sources.EmojiAutocompletableSource\$observeEmojiAutocompletables\$1",
                "call",
                2,
            ),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val set = call.args[0] as? EmojiSet ?: return
                    try {
                        val more = outside()
                        if (more.isEmpty()) return
                        val servers = LinkedHashMap<Long, List<Emoji>>(set.customEmojis)
                        servers[NO_SERVER] = emojisOf(more, set)
                        call.args[0] = EmojiSet(set.unicodeEmojis, servers, set.emojiIndex, set.recentEmojis, set.favoriteEmoji)
                    } catch (e: Throwable) {
                        logger.error("Couldn't add favorites to the emoji suggestions", e)
                    }
                }
            },
        )
    }

    private fun emojisOf(emojis: List<OutsideEmoji>, among: EmojiSet): List<Emoji> {
        val names = OutsideEmojis.shownNames(emojis, namesIn(among))
        return emojis.mapIndexed { at, emoji ->
            ModelEmojiCustom(emoji.id, emoji.name, emptyList(), true, false, 0, names[at], emoji.animated, true, true, NO_SERVER)
        }
    }

    /** The names, in lower case, that [emojis] uses. */
    @Synchronized
    private fun namesIn(emojis: EmojiSet): Set<String> {
        lastNames?.let { if (it.first.get() === emojis) return it.second }
        val names = HashSet<String>()
        for (name in StoreStream.getEmojis().unicodeEmojisNamesMap.keys) names.add(name.lowercase(Locale.ROOT))
        for ((server, list) in emojis.customEmojis) {
            if (server != NO_SERVER) for (emoji in list) names.add(emoji.firstName.lowercase(Locale.ROOT))
        }
        lastNames = WeakReference(emojis) to names
        return names
    }

    private fun redrawAll() {
        for (entry in ArrayList(states.entries)) redraw(entry.key ?: continue, entry.value)
    }

    private fun redraw(picker: EmojiPickerViewModel, state: EmojiPickerViewModel.StoreState.Emoji) {
        try {
            handleState.invoke(picker, state)
        } catch (e: Throwable) {
            logger.error("Couldn't update the emoji picker", e)
        }
    }

    // endregion

    private fun patchText(method: Method, at: Int) {
        patcher.patch(
            method,
            // After Paste stickers, which may keep the message for later.
            object : XC_MethodHook(PRIORITY_HIGHEST - 1) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val text = call.args[at] as? String ?: return
                    if (kept.isEmpty() || !text.contains(":")) return
                    try {
                        val emojis = outside()
                        if (emojis.isEmpty()) return
                        val ids = HashSet<Long>()
                        for (emoji in emojis) ids.add(emoji.id)
                        call.args[at] = fakeEmojis.asLinks(OutsideEmojis.resolve(text, emojis)) { id, _ -> id in ids }
                    } catch (e: Throwable) {
                        logger.error("Couldn't turn a message's favorite emojis into links", e)
                    }
                }
            },
        )
    }

    /** The method Discord calls: the bridge taking objects when there is one, else the only one. */
    private fun callOf(className: String, name: String, params: Int): Method {
        val calls = Class.forName(className).declaredMethods.filter { it.name == name && it.parameterTypes.size == params }
        return calls.firstOrNull { it.isBridge } ?: calls.first()
    }

    private companion object {
        const val KEPT = "anyEmojiFavorites"
        const val MAX_KEPT = 300
        const val SETTLE_MS = 300L

        /** The server these emojis are listed under. */
        const val NO_SERVER = -1L
    }
}
