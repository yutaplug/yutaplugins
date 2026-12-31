package com.github.yutaplug.fixes.skintones

import android.content.Context
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.view.Gravity
import com.discord.widgets.chat.input.expression.ExpressionTrayTab
import com.discord.widgets.chat.input.expression.ExpressionTrayViewModel
import com.discord.widgets.chat.input.expression.WidgetExpressionTray
import com.discord.widgets.chat.input.autocomplete.EmojiAutocompletable
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.ModelEmojiUnicode
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.discord.widgets.chat.input.emoji.EmojiPickerViewModel
import com.discord.widgets.chat.input.emoji.WidgetEmojiPicker
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ProtoMessage
import com.github.yutaplug.fixes.ThemeUi
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Emoji skin tones, like newer Discord: a hand button next to the emoji picker's search bar picks a skin tone, and
 * every emoji that has skin tones is shown (and sent, and reacted with) in it. The tone is your account's own setting
 * (`text_and_images.diversity_surrogate` in the settings protobuf), so it's the same as on the official apps.
 */
internal class SkinTonesFix :
    Fix(
        "SkinTones",
        "Emoji skin tones",
        "Pick a skin tone from the button next to the emoji picker's search bar, like newer Discord. Emojis with skin " +
            "tones are shown and sent in it. Saved to your account.",
    ) {
    /** The chosen tone's modifier (🏻 to 🏿), or "" for the default yellow. */
    @Volatile private var tone = ""

    /** Each picker's last store state, to build its lists again when the tone changes. */
    private val lastStates = WeakHashMap<EmojiPickerViewModel, Any>()

    override fun start(context: Context) {
        tone = settings.getString(TONE_KEY, "")
        Utils.threadPool.execute { readSaved() }

        // The picker's lists (favorites, frequent, each category, search results) are all built here.
        val companion = EmojiPickerViewModel.Companion::class.java
        patcher.patch(
            companion.declaredMethods.first { it.name == "buildEmojiListItems" },
            PreHook { call ->
                @Suppress("UNCHECKED_CAST")
                val emojis = call.args[0] as? Collection<Emoji> ?: return@PreHook
                call.args[0] = inChosenTone(emojis)
            },
        )
        // Emoji suggestions while typing (":thumbs…") show and insert the toned emoji too.
        patcher.patch(
            EmojiAutocompletable::class.java.getDeclaredConstructor(Emoji::class.java, java.lang.Boolean.TYPE),
            PreHook { call -> if (tone.isNotEmpty()) call.args[0] = toned(call.args[0] as Emoji) },
        )
        val handle = EmojiPickerViewModel::class.java.declaredMethods.first { it.name == "handleStoreState" }
        patcher.patch(
            handle,
            PreHook { call -> synchronized(lastStates) { lastStates[call.thisObject as EmojiPickerViewModel] = call.args[0] } },
        )

        patcher.patch(
            WidgetEmojiPicker::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                // The reaction picker's search bar (the chat box's picker hides this toolbar).
                try {
                    addButton(call.args[0] as View, "emoji_search_bar")
                } catch (e: Throwable) {
                    logger.error("Couldn't add the skin tone button", e)
                }
            },
        )

        // The chat box's emoji, GIF and sticker tray: its search bar is shared, so the hand shows on the Emoji tab only.
        patcher.patch(
            WidgetExpressionTray::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    addButton(call.args[0] as View, "expression_tray_search_bar")?.let { trayButtons[call.thisObject as WidgetExpressionTray] = WeakReference(it) }
                } catch (e: Throwable) {
                    logger.error("Couldn't add the skin tone button to the tray", e)
                }
            },
        )
        patcher.patch(
            WidgetExpressionTray::class.java.declaredMethods.first { it.name == "handleViewState" },
            Hook { call ->
                val state = call.args[0] as ExpressionTrayViewModel.ViewState
                val button = trayButtons[call.thisObject as WidgetExpressionTray]?.get() ?: return@Hook
                setButtonShown(button, state.selectedExpressionTab == ExpressionTrayTab.EMOJI)
            },
        )
    }

    /** Each tray's button, held weakly: the button's screen holds the tray, so a strong value kept every tray alive. */
    private val trayButtons = WeakHashMap<WidgetExpressionTray, WeakReference<View>>()

    override fun stop(context: Context) {
        tone = ""
        rebuildPickers()
        synchronized(lastStates) { lastStates.clear() }
        parentsByToned = null
    }

    // region tones

    /** [emoji] in the chosen tone when it has one: its version with that modifier (for both people, if two). */
    private fun toned(emoji: Emoji): Emoji {
        val unicode = emoji as? ModelEmojiUnicode ?: return emoji
        if (!unicode.isHasDiversity) return emoji
        return inTone(unicode, tone) ?: emoji
    }

    /**
     * A picker list in the chosen tone. Recently used and favorites can hold an emoji already in a tone (once one was
     * sent in it), which has no tones of its own: it's shown as its base emoji in the chosen tone, like the others,
     * and with the default yellow as the base. An emoji that then shows up twice is listed once, where it came first.
     */
    private fun inChosenTone(emojis: Collection<Emoji>): List<Emoji> {
        val listed = HashSet<String>()
        val result = ArrayList<Emoji>(emojis.size)
        for (emoji in emojis) {
            val shown = toned(baseOf(emoji))
            if (listed.add(shown.uniqueId)) result.add(shown)
        }
        return result
    }

    /** The emoji [emoji] is a skin tone of, or [emoji] itself. */
    private fun baseOf(emoji: Emoji): Emoji {
        val unicode = emoji as? ModelEmojiUnicode ?: return emoji
        if (unicode.isHasDiversity) return emoji
        val surrogates = unicode.surrogates ?: return emoji
        var toned = false
        for (modifier in MODIFIERS) if (surrogates.contains(modifier)) toned = true
        if (!toned) return emoji
        return parents()[surrogates] ?: emoji
    }

    /** Each toned emoji's characters, to the emoji it's a tone of. Built once, from the emojis' own tone lists. */
    @Volatile private var parentsByToned: Map<String, ModelEmojiUnicode>? = null

    private fun parents(): Map<String, ModelEmojiUnicode> {
        parentsByToned?.let { return it }
        val map = HashMap<String, ModelEmojiUnicode>()
        for (emoji in StoreStream.getEmojis().unicodeEmojiSurrogateMap.values) {
            if (!emoji.isHasDiversity) continue
            for (child in emoji.diversityChildren ?: continue) child.surrogates?.let { map[it] = emoji }
        }
        // Only kept once the emojis were there (they load after startup).
        if (map.isNotEmpty()) parentsByToned = map
        return map
    }

    private fun inTone(emoji: ModelEmojiUnicode, modifier: String): ModelEmojiUnicode? {
        if (modifier.isEmpty()) return null
        val children = emoji.diversityChildren ?: return null
        for (child in children) {
            val surrogates = child.surrogates ?: continue
            if (!surrogates.contains(modifier)) continue
            var other = false
            for (candidate in MODIFIERS) if (candidate != modifier && surrogates.contains(candidate)) other = true
            if (!other) return child
        }
        return null
    }

    private fun setTone(modifier: String) {
        if (modifier == tone) return
        tone = modifier
        settings.setString(TONE_KEY, modifier)
        rebuildPickers()
        Utils.threadPool.execute { save(modifier) }
    }

    /**
     * Open pickers build their lists again from their last store state, now in the new tone. On the main thread:
     * Discord runs this there (its store updates are observed on the UI thread), and its view state goes to views.
     */
    private fun rebuildPickers() {
        val pickers = synchronized(lastStates) { HashMap(lastStates) }
        if (pickers.isEmpty()) return
        val handle = EmojiPickerViewModel::class.java.declaredMethods.first { it.name == "handleStoreState" }.apply { isAccessible = true }
        Utils.mainThread.post {
            for ((model, state) in pickers) {
                try {
                    handle.invoke(model, state)
                } catch (e: Throwable) {
                    logger.error("Couldn't refresh the emoji picker", e)
                }
            }
        }
    }

    // endregion

    // region button

    /**
     * A hand emoji in the chosen tone right of a search bar: the reaction picker's own (in its toolbar), or the chat
     * box's tray's, which it shares with GIFs and stickers. The search bar is moved into a row with the hand and
     * keeps its own look; tapping the hand opens the tones.
     */
    private fun addButton(root: View, searchName: String): View? {
        val search = root.findViewById<View>(Utils.getResId(searchName, "id")) ?: return null
        val parent = search.parent as? ViewGroup ?: return null
        if (parent.findViewWithTag<View>(BUTTON_TAG) != null) return parent.findViewWithTag(BUTTON_TAG)
        val context = root.context
        val index = parent.indexOfChild(search)
        val params = search.layoutParams
        parent.removeView(search)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            // Not centered: that moves both down by half of what their top margin is bigger than their bottom one.
            gravity = Gravity.TOP
        }
        // The search bar keeps its margins, except on the right, where the hand now is.
        val searchParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        (params as? ViewGroup.MarginLayoutParams)?.let { searchParams.setMargins(it.leftMargin, it.topMargin, 0, it.bottomMargin) }
        row.addView(search, searchParams)
        val size = ThemeUi.dp(context, 40)
        val button = SimpleDraweeView(context).apply {
            tag = BUTTON_TAG
            contentDescription = context.getString(Utils.getResId("emoji_modifier_menu_button", "string"))
            val pad = ThemeUi.dp(context, 8)
            setPadding(pad, pad, pad, pad)
            setOnClickListener { showTones(this) }
        }
        showHand(button, tone)
        val gap = ThemeUi.dp(context, 4)
        val sideMargin = (params as? ViewGroup.MarginLayoutParams)?.rightMargin ?: gap
        row.addView(
            button,
            LinearLayout.LayoutParams(size, size).apply {
                marginStart = gap
                marginEnd = Math.max(0, sideMargin - gap)
                // Centered on the search bar, which sits between its own top and bottom margins.
                topMargin = (params as? ViewGroup.MarginLayoutParams)?.topMargin ?: 0
                bottomMargin = (params as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
            },
        )
        val rowParams = if (params is ViewGroup.MarginLayoutParams) {
            // The row takes the search bar's place; the margins now belong to its children.
            params.setMargins(0, 0, 0, 0)
            params.width = ViewGroup.LayoutParams.MATCH_PARENT
            params
        } else {
            params
        }
        parent.addView(row, index, rowParams)
        return button
    }

    /**
     * Shows or hides the tray's hand (GIFs and stickers share the search bar, without it). The hand's margins stand in
     * for the search bar's right margin, so a hidden hand gives it back; without that, the GIF and sticker search
     * bars ran to the screen's edge.
     */
    private fun setButtonShown(button: View, shown: Boolean) {
        val visibility = if (shown) View.VISIBLE else View.GONE
        if (button.visibility == visibility) return
        button.visibility = visibility
        val search = (button.parent as? ViewGroup)?.getChildAt(0) ?: return
        val searchParams = search.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val own = button.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        searchParams.rightMargin = if (shown) 0 else own.marginStart + own.marginEnd
        search.layoutParams = searchParams
    }

    private fun hand(): ModelEmojiUnicode? {
        val names = StoreStream.getEmojis().unicodeEmojisNamesMap
        return names["raised_hand"] ?: names["hand_splayed"] ?: names["thumbsup"]
    }

    private fun showHand(view: SimpleDraweeView, modifier: String) {
        val base = hand() ?: return
        val shown = inTone(base, modifier) ?: base
        MGImages.setImage(view, shown.getImageUri(false, ThemeUi.dp(view.context, 24), view.context))
    }

    /** Discord's floating menu card (the server long-press menu's), holding the six hands to pick from. */
    private fun showTones(anchor: SimpleDraweeView) {
        val context = anchor.context
        val card = LayoutInflater.from(context).inflate(Utils.getResId("widget_guild_context_menu", "layout"), null) as ViewGroup
        card.visibility = View.VISIBLE
        val column = card.getChildAt(0) as? ViewGroup ?: return
        column.removeAllViews()
        column.minimumWidth = 0
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val pad = ThemeUi.dp(context, 6)
            setPadding(pad, pad, pad, pad)
        }
        column.addView(row)
        val popup = PopupWindow(card, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.elevation = ThemeUi.dp(context, 4).toFloat()
        val size = ThemeUi.dp(context, 44)
        for (modifier in listOf("") + MODIFIERS) {
            val option = FrameLayout(context).apply {
                val pad = ThemeUi.dp(context, 6)
                setPadding(pad, pad, pad, pad)
                // The current one stands out like a selected item.
                if (modifier == tone) setBackgroundColor(ThemeUi.color(context, "colorBackgroundModifierSelected", 0x33FFFFFF))
                setOnClickListener {
                    popup.dismiss()
                    setTone(modifier)
                    showHand(anchor, modifier)
                }
            }
            val image = SimpleDraweeView(context)
            option.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            showHand(image, modifier)
            row.addView(option, LinearLayout.LayoutParams(size, size))
        }
        popup.showAsDropDown(anchor, -size * 5, 0)
    }

    // endregion

    // region account setting

    /** Reads the tone from the account (another device may have changed it). */
    private fun readSaved() {
        try {
            val settings = settingsProto("GET", null)
            val saved = ProtoMessage.read(settings).child(TEXT_AND_IMAGES)?.child(DIVERSITY_SURROGATE)?.text(1) ?: ""
            val modifier = if (saved in MODIFIERS) saved else ""
            if (modifier != tone) {
                tone = modifier
                this.settings.setString(TONE_KEY, modifier)
                rebuildPickers()
            }
        } catch (e: Throwable) {
            logger.warn("Couldn't read the skin tone setting: ${e.message}")
        }
    }

    /** Saves the tone to the account: the whole text and images section, with its other fields as they were. */
    private fun save(modifier: String) {
        try {
            val current = settingsProto("GET", null)
            val section = ProtoMessage.read(current).child(TEXT_AND_IMAGES) ?: ProtoMessage.EMPTY
            val value = if (modifier.isEmpty()) ByteArray(0) else ProtoMessage.text(1, modifier)
            val updated = section.replacing(DIVERSITY_SURROGATE, ProtoMessage.nested(DIVERSITY_SURROGATE, value))
            val body = JSONObject()
                .put("settings", Base64.encodeToString(ProtoMessage.nested(TEXT_AND_IMAGES, updated.toBytes()), Base64.NO_WRAP))
                .put("required_data_version", ProtoMessage.read(current).child(1)?.number(3) ?: 0L)
            settingsProto("PATCH", body)
        } catch (e: Throwable) {
            logger.warn("Couldn't save the skin tone: ${e.message}")
            Utils.mainThread.post { Utils.showToast("Couldn't save the skin tone to your account: ${e.message}") }
        }
    }

    private fun settingsProto(method: String, body: JSONObject?): ByteArray {
        Http.Request.newDiscordRNRequest(ROUTE, method).use { request ->
            request.setRequestTimeout(15_000)
            request.setHeader("Content-Type", "application/json")
            if (body == null) request.execute() else request.executeWithBody(body.toString())
            val status = request.conn.responseCode
            val stream = if (status / 100 == 2) request.conn.inputStream else request.conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status / 100 != 2) {
                val message = try {
                    JSONObject(text).optString("message")
                } catch (_: Throwable) {
                    ""
                }
                throw IllegalStateException(message.ifEmpty { "HTTP $status" })
            }
            return Base64.decode(JSONObject(text).getString("settings"), Base64.DEFAULT)
        }
    }

    // endregion

    companion object {
        /** Modern emoji panel finds the button by it. */
        const val BUTTON_TAG = "fixes.skinToneButton"

        private const val TONE_KEY = "skinTone"
        private const val ROUTE = "/users/@me/settings-proto/1"
        private const val TEXT_AND_IMAGES = 6
        private const val DIVERSITY_SURROGATE = 1
        private val MODIFIERS = listOf("🏻", "🏼", "🏽", "🏾", "🏿")
    }
}
