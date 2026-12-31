package com.github.yutaplug.fixes.fakenitro

import android.content.Context
import android.os.Bundle
import android.view.View
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.EmojiSet
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.stores.StoreEmoji
import com.discord.stores.StoreStream
import com.discord.widgets.chat.MessageManager
import com.discord.widgets.chat.input.emoji.EmojiPickerViewModel
import com.discord.widgets.chat.input.emoji.WidgetEmojiPickerSheet
import com.discord.widgets.forums.ForumPostCreateManager
import com.github.yutaplug.fixes.ChatRows
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.FixOption
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.IdentityHashMap
import java.util.WeakHashMap

/**
 * Emojis that need Nitro can be picked in the chat box, and are sent as a link to their picture. Discord's servers
 * turn a real one into plain `:name:` text. The same goes for "unavailable" ones, which nobody can use, with Nitro or
 * not: those over a server's limit after it lost its boosts.
 *
 * The chat box's picker and suggestions get a copy of Discord's emoji lists in which every emoji can be used. The
 * reaction and status pickers keep Discord's own, as a link can't be used there. What needs a link is only decided
 * when the message is sent, from the channel it goes to.
 */
internal class FakeEmojisFix :
    Fix(
        "NitroSpoof",
        "Fake emojis",
        "Use animated emojis and emojis from other servers without Nitro, and emojis that are locked because their " +
            "server lost its boosts. They're sent as a link to the emoji's picture. With this on, such links are shown " +
            "as normal emojis, and people without it see a picture if you can embed links in the channel. Doesn't work " +
            "for reactions.",
        requiresRestart = true,
        warning = "Getting around Nitro is against Discord's terms.",
    ) {
    override val alsoReplaces get() = listOf("FreeNitroEmojis")

    private val size = FixChoice(
        "fakeEmojiSize",
        "Size",
        "How big the picture is for people who don't have this option or a mod like it. You see a normal emoji, " +
            "unless \"Show as pictures\" is on.",
        listOf(
            "Tiny (32 pixels)" to "32",
            "Small (48 pixels)" to "48",
            "Medium (64 pixels)" to "64",
            "Large (96 pixels)" to "96",
            "Largest (128 pixels)" to "128",
        ),
        MediaLinks.EMOJI_SIZE.toString(),
    )

    private val invisible = FixOption(
        "fakeEmojiInvisibleText",
        "Invisible link text",
        "In a message with other text or emojis, each link is named after its emoji. This names it with an invisible " +
            "character instead, so people without this option only see a gap there, and the picture under the message.",
        false,
    )

    private val plain = FixOption(
        "fakeEmojiPlainLinks",
        "Send as plain links",
        "In a message with other text or emojis, sends each emoji as its full link instead of as text with the link " +
            "behind it. \"Invisible link text\" does nothing with this on.",
        false,
    )

    private val pictures = FixOption(
        "fakeEmojiAsPictures",
        "Show as pictures",
        "Shows fake emojis, yours and other people's, like people without this option see them: as a link with its " +
            "picture or GIF under the message, instead of as a normal emoji.",
        false,
    )

    override val fixChoices get() = listOf(size)

    override val fixOptions get() = listOf(pictures, plain, invisible)

    // The others are read for each message that's sent.
    override fun onChoiceChanged(choice: FixChoice) {}

    override fun onOptionChanged(option: FixOption) {
        if (option !== pictures || !started) return
        rows.asSent = isOptionOn(pictures)
        ChatRows.rebuild()
    }

    private val rows by lazy {
        LinkRows("/emojis/", logger) { message ->
            val ids = HashSet<Long>()
            val text = MediaLinks.linksToEmojis(message.content, ids)
            if (text == null) null else LinkRows.copy(message, text, ids.map { "/emojis/$it." }, emptyList())
        }
    }

    /** The last lists the sheet pickers were given, as Discord made them. Each outlives its sheet. */
    private val sheetStates = WeakHashMap<EmojiPickerViewModel, EmojiPickerViewModel.StoreState.Emoji>()

    /** Whether the picker sheet that's open was opened from the chat box (searching), not to react. */
    private var sheetIsForChat = false

    /** The last list that was unlocked and the result: the picker asks again for every letter searched. */
    private var lastUnlocked: Pair<WeakReference<EmojiSet>, EmojiSet>? = null

    /** Set on a thread while the message menu asks for its emojis there. */
    private val forMessageMenu = ThreadLocal<Boolean>()

    /** Runs [ask], which asks for a chat's emojis to react with: Discord's own list, as a link can't be used there. */
    fun <T> forReactions(ask: () -> T): T {
        forMessageMenu.set(true)
        try {
            return ask()
        } finally {
            forMessageMenu.remove()
        }
    }

    private val sheetListener by lazy {
        WidgetEmojiPickerSheet::class.java.getDeclaredField("emojiPickerListenerDelegate").apply { isAccessible = true }
    }

    /** Whether [sheet] was opened from the chat box, not to react or for a status. */
    fun isForChat(sheet: WidgetEmojiPickerSheet): Boolean = sheetListener.get(sheet)?.javaClass?.name == CHAT_BOX_LISTENER

    private val handleState by lazy {
        EmojiPickerViewModel::class.java.declaredMethods.first { it.name == "handleStoreState" }.apply { isAccessible = true }
    }

    override fun start(context: Context) {
        patchLists()
        patchPickers()
        patchSending()
        rows.asSent = isOptionOn(pictures)
        rows.start(patcher)
    }

    override fun stop(context: Context) {
        rows.stop()
        sheetStates.clear()
        lastUnlocked = null
        sheetIsForChat = false
    }

    // region choosing

    private fun patchLists() {
        // Without the permission to use other servers' emojis Discord leaves them out. A link doesn't need it.
        patcher.patch(
            callOf("com.discord.stores.StoreEmoji\$getEmojiSet\$hasExternalEmojiPermissionObservable\$1", 1),
            Hook { call -> if (!Sending.hasNitro()) call.result = true },
        )
        // The message menu's emojis are reactions, so it keeps Discord's list, without what you can't use.
        patcher.patch(
            callOf("com.discord.widgets.chat.list.actions.WidgetChatListActions\$Model\$Companion\$get\$2", 1),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(call: MethodHookParam) = forMessageMenu.set(true)

                override fun afterHookedMethod(call: MethodHookParam) = forMessageMenu.remove()
            },
        )
        // The suggestions' list leaves out what you can't use and what's locked, unless it's asked for. The list for
        // editing a message has to be the same: emojis with the same name are numbered by their place in it.
        patcher.patch(
            StoreEmoji::class.java.getDeclaredMethod(
                "getEmojiSet",
                StoreEmoji.EmojiContext::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            ),
            PreHook { call ->
                if (call.args[0] !is StoreEmoji.EmojiContext.Chat || forMessageMenu.get() == true) return@PreHook
                call.args[1] = true
                call.args[2] = true
            },
        )
        // Highest: "Emojis with the same name" replaces this one.
        patcher.patch(
            callOf(
                "com.discord.widgets.chat.input.autocomplete.sources.EmojiAutocompletableSource\$observeEmojiAutocompletables\$1",
                2,
            ),
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    call.args[0] = unlocked(call.args[0] as? EmojiSet ?: return)
                }
            },
        )
    }

    private fun patchPickers() {
        patcher.patch(
            handleState,
            // Lowest: other fixes keep the state to give it again later, which has to be Discord's own.
            object : XC_MethodHook(PRIORITY_LOWEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val state = call.args[0] as? EmojiPickerViewModel.StoreState.Emoji ?: return
                    val picker = call.thisObject as EmojiPickerViewModel
                    if (picker !is EmojiPickerViewModel.Inline) {
                        sheetStates[picker] = state
                        if (!sheetIsForChat) return
                    }
                    call.args[0] = unlocked(state)
                }
            },
        )
        // Every picker sheet of a screen shares one view model, so its lists are made again when the next sheet is for
        // something else.
        patcher.patch(
            WidgetEmojiPickerSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            PreHook { call ->
                val forChat = isForChat(call.thisObject as WidgetEmojiPickerSheet)
                if (forChat == sheetIsForChat) return@PreHook
                sheetIsForChat = forChat
                for (entry in ArrayList(sheetStates.entries)) {
                    try {
                        handleState.invoke(entry.key ?: continue, entry.value)
                    } catch (e: Throwable) {
                        logger.error("Couldn't update the emoji picker", e)
                    }
                }
            },
        )
    }

    private fun unlocked(state: EmojiPickerViewModel.StoreState.Emoji): EmojiPickerViewModel.StoreState.Emoji {
        val last = lastUnlocked
        val emojis = if (last != null && last.first.get() === state.emojiSet) {
            last.second
        } else {
            unlocked(state.emojiSet).also { lastUnlocked = WeakReference(state.emojiSet) to it }
        }
        return EmojiPickerViewModel.StoreState.Emoji(
            emojis,
            state.emojiContext,
            state.allGuilds,
            state.searchInputStringUpper,
            state.allowEmojisToAnimate,
            state.selectedCategoryItemId,
            LinkedHashSet(state.favoriteEmoji.map { unlocked(it) }),
        )
    }

    /** [emojis] with every emoji usable and available. Each unlocked one is made once, also when it's in several lists. */
    private fun unlocked(emojis: EmojiSet): EmojiSet {
        val made = IdentityHashMap<Emoji, Emoji>()
        fun each(list: Collection<Emoji>): List<Emoji> = list.map { emoji ->
            if (emoji.isUsable && emoji.isAvailable) emoji else made[emoji] ?: unlocked(emoji).also { made[emoji] = it }
        }
        val servers = LinkedHashMap<Long, List<Emoji>>()
        for ((server, list) in emojis.customEmojis) servers[server] = each(list)
        return EmojiSet(emojis.unicodeEmojis, servers, emojis.emojiIndex, each(emojis.recentEmojis), LinkedHashSet(each(emojis.favoriteEmoji)))
    }

    private fun unlocked(emoji: Emoji): Emoji {
        if (emoji !is ModelEmojiCustom || (emoji.isUsable && emoji.isAvailable)) return emoji
        return ModelEmojiCustom(
            emoji.id,
            emoji.name,
            emoji.roles,
            emoji.isRequireColons,
            emoji.isManaged,
            emoji.disambiguationIndex,
            // Its name with its number, like "cat-1".
            emoji.firstName,
            emoji.isAnimated,
            true,
            true,
            emoji.guildId,
        )
    }

    /** The `call` Rx invokes: the bridge taking objects when there is one, else the only one. */
    private fun callOf(className: String, params: Int): Method {
        val calls = Class.forName(className).declaredMethods.filter { it.name == "call" && it.parameterTypes.size == params }
        return calls.firstOrNull { it.isBridge } ?: calls.first()
    }

    // endregion

    // region sending

    private fun patchSending() {
        patchText(Sending.send, 0) { it[3] as Long? ?: StoreStream.getChannelsSelected().id }
        // Message, channel, text, ...
        patchText(MessageManager::class.java.declaredMethods.first { it.name == "editMessage" }, 2) { it[1] as Long }
        // Context, message manager, channel, archive time, text, ...
        patchText(
            ForumPostCreateManager::class.java.declaredMethods.first { it.name == "createForumPostWithMessage" },
            4,
        ) { it[2] as Long }
    }

    private fun patchText(method: Method, at: Int, channelOf: (Array<Any?>) -> Long) {
        patcher.patch(
            method,
            // After Paste stickers, which may keep the message for later.
            object : XC_MethodHook(PRIORITY_HIGHEST - 1) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    val text = call.args[at] as? String ?: return
                    try {
                        call.args[at] = withLinks(text, channelOf(call.args))
                    } catch (e: Throwable) {
                        logger.error("Couldn't turn a message's emojis into links", e)
                    }
                }
            },
        )
    }

    private fun withLinks(text: String, channelId: Long): String {
        val nitro = Sending.hasNitro()
        val server = Sending.serverOf(channelId)
        val mayUseOthers = Sending.mayUseOtherEmojis(server, channelId)
        return asLinks(text) { id, animated ->
            val emoji = Sending.emoji(id)
            when {
                // Another server's, pasted: only Nitro might be able to send it.
                emoji == null -> !nitro
                !emoji.isAvailable -> true
                emoji.guildId == server -> animated && !nitro
                // Managed ones (Twitch) work everywhere, but not animated.
                else -> !mayUseOthers || !(nitro || (emoji.isManaged && !animated))
            }
        }
    }

    /** [text] with the emojis [check] picks as links, the way this fix's options say. Works while it's off too. */
    fun asLinks(text: String, check: MediaLinks.EmojiCheck): String {
        val pixels = choiceOf(size).toIntOrNull() ?: MediaLinks.EMOJI_SIZE
        return MediaLinks.emojisToLinks(text, pixels, isOptionOn(invisible), isOptionOn(plain), check)
    }

    // endregion

    private companion object {
        /** What the chat box gives its emoji picker to answer to. */
        const val CHAT_BOX_LISTENER =
            "com.discord.widgets.chat.input.WidgetChatInputAttachments\$createAndConfigureExpressionFragment\$emojiPickerListener\$1"
    }
}
