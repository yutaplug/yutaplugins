package com.github.yutaplug.fixes.stickerpaste

import android.app.Activity
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RelativeLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.sticker.Sticker
import com.discord.stores.StoreStream
import com.discord.utilities.dimen.DimenUtils
import com.discord.views.sticker.StickerView
import com.discord.widgets.chat.MessageManager
import com.discord.widgets.chat.input.ChatInputViewModel
import com.discord.widgets.chat.input.WidgetChatInput
import com.discord.widgets.chat.input.sticker.StickerPickerViewModel
import com.github.yutaplug.fixes.Fix
import com.lytefast.flexinput.fragment.FlexInputFragment
import de.robv.android.xposed.XC_MethodHook
import java.lang.ref.WeakReference

/**
 * Picking a sticker puts it in the chat box, as in newer Discord, instead of sending it: it shows above the chat box
 * (in a copy of Discord's sticker suggestions card, whose ✕ takes it out), and goes with the next message you send,
 * even an empty one.
 *
 * Both ways of sending end in [MessageManager.sendMessage], too big for ART to inline, so its hook always runs. While the
 * sticker picker sends (after Discord checked permissions, Nitro and slowmode), its sticker is kept instead; when the
 * chat box sends, the kept sticker is added to the message.
 *
 * The chat box's sends are told by the result handler only they pass, not by hooking [ChatInputViewModel.sendMessage]:
 * plugins replace that one (AnonymousFiles does), and hooks that run after a replacing one are skipped. Which runs first
 * is random on each start, so the sticker sometimes stayed behind and an empty message was sent.
 */
internal class StickerInChatBox :
    Fix(
        "StickerPaste",
        "Paste stickers",
        "Picking a sticker puts it in the chat box instead of sending it right away, so you can add a message.",
    ) {
    /**
     * A sticker waiting in a chat box: sent as itself, or as [link] when the FakeStickers plugin sends it (a sticker
     * you can't use, posted as its image's link).
     */
    private class Pending(val sticker: Sticker, val link: String?)

    /** The sticker waiting in each channel's chat box. */
    private val waiting = HashMap<Long, Pending>()

    /** Whether the sticker picker is sending now (main thread only). */
    private var fromPicker = false

    /** The sticker the message being sent took along, to put back if the message is refused. */
    private var sentWith: Pair<Long, Pending>? = null

    private var chatBox: WeakReference<WidgetChatInput>? = null
    private var editingMessage = false
    private var card: StickerCard? = null

    /** Whether the send button is shown only because of a sticker (then it's this fix's to turn back). */
    private var sendShownForSticker = false

    override fun start(context: Context) {
        // Loaded before hooking: ART can lose hooks on a class it loads afterwards.
        for (type in arrayOf(MessageManager::class.java, StickerPickerViewModel::class.java)) {
            Class.forName(type.name, true, type.classLoader)
        }
        val pick = StickerPickerViewModel::class.java.getDeclaredMethod("onStickerSelected", Sticker::class.java)
        // Both at the highest priority, so a plugin that replaces the method can't skip them.
        patcher.patch(
            pick,
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) {
                    fromPicker = true
                }

                override fun afterHookedMethod(call: MethodHookParam) {
                    fromPicker = false
                }
            },
        )

        val send = MessageManager::class.java.declaredMethods.first { it.name == "sendMessage" && it.parameterTypes.size == 9 }
        patcher.patch(
            send,
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                override fun beforeHookedMethod(call: MethodHookParam) = onSend(call)

                override fun afterHookedMethod(call: MethodHookParam) {
                    val took = sentWith ?: return
                    sentWith = null
                    // Refused (too long, slowmode...): the sticker goes back in the chat box.
                    if (call.result != true) put(took.first, took.second)
                }
            },
        )

        patcher.patch(
            WidgetChatInput::class.java.getDeclaredMethod("configureUI", ChatInputViewModel.ViewState::class.java),
            Hook { call ->
                chatBox = WeakReference(call.thisObject as WidgetChatInput)
                editingMessage = (call.args[0] as? ChatInputViewModel.ViewState.Loaded)?.isEditing == true
                show()
            },
        )
        // The chat box sets its send button from its text and files alone (FlexInputFragment$d, which Kotlin can't
        // name); a waiting sticker counts too.
        for (method in Class.forName(FlexInputFragment::class.java.name + "\$d").declaredMethods) {
            if (method.name == "invoke" && method.parameterTypes.size == 1 && !method.isBridge) {
                patcher.patch(
                    method,
                    Hook {
                        sendShownForSticker = false
                        sendButton()
                    },
                )
            }
        }
    }

    override fun stop(context: Context) {
        waiting.clear()
        sentWith = null
        fromPicker = false
        show()
        card?.detach()
        card = null
        chatBox = null
    }

    private fun onSend(call: XC_MethodHook.MethodHookParam) {
        val stickers = call.args[4] as List<*>
        if (fromPicker) {
            // The picker sends its one sticker and nothing else.
            val sticker = stickers.singleOrNull() as? Sticker ?: return
            fromPicker = false
            put(StoreStream.getChannelsSelected().id, Pending(sticker, null))
            call.result = true
            return
        }
        if (call.args[8]?.javaClass?.name != CHAT_BOX_HANDLER) {
            fakeSticker(call, stickers)?.let { pending ->
                put(StoreStream.getChannelsSelected().id, pending)
                call.result = true
            }
            return
        }
        if (stickers.isNotEmpty()) return
        val channel = call.args[3] as Long? ?: StoreStream.getChannelsSelected().id
        val pending = waiting.remove(channel)
        if (pending != null) {
            val link = pending.link
            if (link == null) {
                call.args[4] = listOf(pending.sticker)
            } else {
                val text = (call.args[0] as String?)?.trim() ?: ""
                call.args[0] = if (text.isEmpty()) link else text + "\n" + link
            }
            sentWith = channel to pending
            later()
            return
        }
        // The send button stays on for a sticker; a quick second tap mustn't send an empty message.
        val text = call.args[0] as String?
        val files = (call.args[2] as MessageManager.AttachmentsRequest?)?.attachments
        if ((text == null || text.trim().isEmpty()) && files.isNullOrEmpty()) call.result = false
    }

    /**
     * The FakeStickers plugin's send, as a sticker to keep: for a sticker you can't use, it skips Discord's sticker
     * send and sends a message that's only the sticker's image link, straight from the picker (not the chat box).
     * Null for anything else, or when the sticker isn't known, so the message goes as it would have.
     */
    private fun fakeSticker(call: XC_MethodHook.MethodHookParam, stickers: List<*>): Pending? {
        if (stickers.isNotEmpty() || call.args[2] != null) return null
        val text = call.args[0] as String? ?: return null
        val match = FAKE_LINK.matcher(text)
        if (!match.matches()) return null
        val id = match.group(1)?.toLongOrNull() ?: return null
        val sticker = knownSticker(id) ?: return null
        return Pending(sticker, text)
    }

    /** A server's sticker or a Nitro pack's, by id. */
    private fun knownSticker(id: Long): Sticker? = try {
        val stores = StoreStream::class.java.getDeclaredField("Companion").get(null)!!
        val guild = stores.javaClass.getMethod("getGuildStickers").invoke(stores) as com.discord.stores.StoreGuildStickers
        guild.getGuildSticker(id) ?: (stores.javaClass.getMethod("getStickers").invoke(stores) as com.discord.stores.StoreStickers).stickers[id]
    } catch (e: Throwable) {
        logger.warn("Couldn't look up a sticker: $e")
        null
    }

    private fun put(channel: Long, pending: Pending) {
        waiting[channel] = pending
        later()
    }

    private fun later() {
        Utils.mainThread.post {
            try {
                show()
            } catch (e: Throwable) {
                logger.error("Could not update the chat box", e)
            }
        }
    }

    private fun current(): Sticker? = if (editingMessage) null else waiting[StoreStream.getChannelsSelected().id]?.sticker

    private fun activity(): Activity? = chatBox?.get()?.activity ?: Utils.appActivity

    private fun <T : View> view(name: String): T? = activity()?.findViewById(Utils.getResId(name, "id"))

    /** Shows the waiting sticker (or nothing) and sets the send button to match. */
    private fun show() {
        val sticker = current()
        if (sticker == null) {
            card?.hide()
        } else {
            val suggestions = view<View>("stickers_suggestions")
            val parentLayout = suggestions?.parent as? ConstraintLayout
            if (suggestions != null && parentLayout != null) {
                val shown = card?.takeIf { it.parentLayout === parentLayout } ?: StickerCard(parentLayout, suggestions).also {
                    card?.detach()
                    card = it
                }
                shown.fill(sticker)
            }
        }
        sendButton()
    }

    private fun sendButton() {
        val button = view<ViewGroup>("send_btn_container") ?: return
        val muted = view<View>("cannot_send_text")?.visibility == View.VISIBLE
        val forSticker = !muted && current() != null
        if (!forSticker && !sendShownForSticker) return
        sendShownForSticker = forSticker
        val enabled: Boolean
        val visible: Boolean
        if (forSticker) {
            enabled = true
            visible = true
        } else {
            // The chat box's own rule again.
            val text = view<EditText>("text_input")?.text?.toString() ?: ""
            val files = (view<RecyclerView>("attachment_preview_list")?.adapter?.itemCount ?: 0) > 0
            enabled = !muted && (text.trim().isNotEmpty() || files)
            visible = text.isNotEmpty() || files
        }
        view<View>("send_btn_image")?.isEnabled = enabled
        button.isEnabled = enabled
        button.visibility = if (visible) View.VISIBLE else View.GONE
        // Plugins that put a button (a mic) in the empty chat box's corner: the send button goes on top.
        if (forSticker) button.bringToFront()
        val input = view<LinearLayout>("main_input_container") ?: return
        val inputPlace = input.layoutParams as? RelativeLayout.LayoutParams ?: return
        // The text box keeps a gap at its end while the send button is hidden.
        if (inputPlace.rules[RelativeLayout.LEFT_OF] != button.id) return
        val gap = if (visible) 0 else DimenUtils.dpToPixels(8)
        if (inputPlace.rightMargin != gap) {
            inputPlace.rightMargin = gap
            input.layoutParams = inputPlace
        }
    }

    /** Discord's sticker suggestions card with one sticker, above Discord's own. */
    private inner class StickerCard(val parentLayout: ConstraintLayout, below: View) {
        private val cardView = LayoutInflater.from(parentLayout.context)
            .inflate(Utils.getResId("widget_chat_input_sticker_suggestions", "layout"), parentLayout, false)
        private val image = cardView.findViewById<StickerView>(Utils.getResId("chat_input_suggested_sticker_1", "id"))
        private var stickerId: Long? = null

        init {
            cardView.id = View.generateViewId()
            var slot = 2
            while (slot <= 4) cardView.findViewById<View>(Utils.getResId("chat_input_suggested_sticker_${slot++}", "id"))?.visibility = View.GONE
            cardView.findViewById<View>(Utils.getResId("chat_input_suggested_sticker_cancel", "id"))?.setOnClickListener {
                waiting.remove(StoreStream.getChannelsSelected().id)
                show()
            }
            val place = ConstraintLayout.LayoutParams(below.layoutParams as ConstraintLayout.LayoutParams)
            place.bottomToTop = below.id
            place.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            parentLayout.addView(cardView, place)
        }

        fun fill(sticker: Sticker) {
            if (stickerId != sticker.id) {
                stickerId = sticker.id
                image.d(sticker, null)
            }
            image.contentDescription = sticker.h()
            cardView.visibility = View.VISIBLE
        }

        fun hide() {
            cardView.visibility = View.GONE
        }

        fun detach() {
            (cardView.parent as? ViewGroup)?.removeView(cardView)
        }
    }

    private companion object {
        /** The result handler the chat box gives its sends (the last argument of [MessageManager.sendMessage]). */
        const val CHAT_BOX_HANDLER =
            "com.discord.widgets.chat.input.ChatInputViewModel\$sendMessage\$sendMessage\$1\$synchronousValidationSucceeded\$1"

        /** FakeStickers' message: a sticker image link and nothing else ("https://media.discordapp.net/stickers/<id>.<ext>?size=160"). */
        val FAKE_LINK: java.util.regex.Pattern =
            java.util.regex.Pattern.compile("https://media\\.discordapp\\.net/stickers/(\\d+)\\.[a-z]+(\\?size=\\d+)?")
    }
}
