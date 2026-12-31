package com.github.yutaplug.fixes.newserversettings.stickers

import android.content.Context
import android.text.InputFilter
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.views.TextInput
import com.discord.models.domain.emoji.Emoji
import com.discord.models.domain.emoji.ModelEmojiCustom
import com.discord.models.domain.emoji.ModelEmojiUnicode
import com.discord.stores.StoreEmoji
import com.discord.stores.StoreStream
import com.discord.utilities.images.MGImages
import com.discord.widgets.chat.input.emoji.EmojiPickerContextType
import com.discord.widgets.chat.input.emoji.EmojiPickerListener
import com.discord.widgets.chat.input.emoji.EmojiPickerNavigator
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.CaptchaRequests
import com.github.yutaplug.fixes.FixOptionsPage
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.newserversettings.stickers.StickersPage.Companion.words
import com.github.yutaplug.fixes.onboarding.PickRow
import com.github.yutaplug.fixes.serverlinks.ServerPages
import com.github.yutaplug.fixes.updater.UpdaterUi
import org.json.JSONObject
import rx.functions.Func0

/**
 * Makes a sticker of [file], or changes [sticker], whose picture can't be. A new one starts with the name and the rest of
 * [draft]. [onDone] gets it as Discord saved it, or null when it was deleted.
 */
internal class StickerEditPage(
    private val guildId: Long,
    private val sticker: ServerSticker?,
    private val file: StickerFile?,
    draft: ServerSticker? = null,
    private val onDone: (ServerSticker?) -> Unit,
) : SettingsPage() {
    private val logger = Logger("Fixes/NewServerSettings")
    private var open = false
    private var sending = false

    /** What the page starts with. */
    private val before = sticker ?: draft
    private var name = before?.name ?: ""
    private var description = before?.description ?: ""
    private var tags = before?.tags ?: ""

    private var nameBox: EditText? = null
    private var descriptionBox: EditText? = null
    private var emojiName: TextView? = null
    private var emojiPicture: SimpleDraweeView? = null
    private var save: MenuItem? = null

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        open = true
        val context = linearLayout.context
        ServerPages.prepare(linearLayout)
        setActionBarTitle(
            if (sticker == null) {
                words(context, "guild_settings_action_filter_sticker_create", "Create Sticker")
            } else {
                words(context, "guild_settings_action_filter_sticker_update", "Update Sticker")
            },
        )
        StoreStream.getGuilds().getGuild(guildId)?.name?.let { setActionBarSubtitle(it) }
        addSave(context)

        val size = ThemeUi.dp(context, PICTURE)
        val box = StickerBox(context)
        addView(box)
        box.layoutParams = LinearLayout.LayoutParams(size, size).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setMargins(0, ThemeUi.dp(context, 8), 0, ThemeUi.dp(context, 8))
        }
        if (sticker != null) box.show(sticker) else file?.let { box.show(it.preview) }

        nameBox = addInput(
            context,
            words(context, "guild_sticker_upload_name_title", "Sticker Name"),
            words(context, "guild_sticker_upload_name_placeholder", "ex: cat hug"),
            name,
            StickerRules.NAME_LENGTH,
        )
        addEmoji(context)
        descriptionBox = addInput(
            context,
            words(context, "guild_sticker_upload_description_title", "Description"),
            "For people who can't see it (optional)",
            description,
            StickerRules.DESCRIPTION_LENGTH,
        )
        if (sticker != null) addDelete(context, sticker)
        setOnBackPressed(
            Func0<Boolean> {
                readInputs()
                val stay = isChanged()
                if (stay) askToDiscard()
                stay
            },
            0,
        )
    }

    override fun onDestroyView() {
        // Kept for when Android makes the view again.
        readInputs()
        open = false
        nameBox = null
        descriptionBox = null
        emojiName = null
        emojiPicture = null
        save = null
        super.onDestroyView()
    }

    private fun addSave(context: Context) {
        val label = SpannableString(words(context, "save", "Save"))
        label.setSpan(ForegroundColorSpan(ThemeUi.color(context, "colorTextLink", UpdaterUi.BRAND)), 0, label.length, 0)
        val item = headerBar.menu.add(Menu.NONE, View.generateViewId(), Menu.NONE, label)
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        item.setOnMenuItemClickListener {
            save()
            true
        }
        item.isEnabled = !sending
        save = item
    }

    private fun addInput(context: Context, title: String, hint: String, value: String, longest: Int): EditText {
        addView(ServerPages.header(context, title))
        val input = TextInput(context, hint, value)
        val side = ThemeUi.dp(context, 12)
        addView(input)
        input.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(side, 0, side, ThemeUi.dp(context, 16)) }
        val box = input.editText
        box.isSaveEnabled = false
        box.setSingleLine(true)
        box.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(longest))
        return box
    }

    private fun readInputs() {
        nameBox?.let { name = it.text.toString().trim() }
        descriptionBox?.let { description = it.text.toString().trim() }
    }

    private fun isChanged() =
        name != (before?.name ?: "").trim() || description != (before?.description ?: "").trim() || tags != (before?.tags ?: "")

    // region the related emoji

    private fun addEmoji(context: Context) {
        val card = PickRow.card(context)
        val title = words(context, "guild_sticker_upload_related_emoji_title", "Related Emoji")
        val (row, shown) = FixOptionsPage.makeValueRow(context, title, "Suggests the sticker when you type this emoji.") { pickEmoji() }
        val size = ThemeUi.dp(context, 24)
        val picture = SimpleDraweeView(context)
        val parts = shown.parent as LinearLayout
        parts.addView(
            picture,
            parts.indexOfChild(shown),
            LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_VERTICAL },
        )
        // The title takes the free space then, or the picture would be far from the emoji's name.
        val label = parts.getChildAt(0)
        label.layoutParams = LinearLayout.LayoutParams(0, label.layoutParams.height, 1f)
        shown.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, shown.layoutParams.height)
        shown.setPaddingRelative(ThemeUi.dp(context, 8), shown.paddingTop, shown.paddingEnd, shown.paddingBottom)
        emojiName = shown
        emojiPicture = picture
        showEmoji()
        card.addView(row)
        addView(card)
    }

    private fun showEmoji() {
        val picture = emojiPicture ?: return
        val emoji = emojiOf(tags)
        picture.visibility = if (emoji == null) View.GONE else View.VISIBLE
        if (emoji != null) MGImages.setImage(picture, emoji.getImageUri(false, picture.layoutParams.width, picture.context))
        emojiName?.text = when {
            emoji != null -> ":${emoji.firstName}:"
            tags.isEmpty() -> words(picture.context, "guild_sticker_upload_related_emoji_placeholder", "Click to select")
            // A deleted emoji's id says nothing.
            tags.toLongOrNull() != null -> "Unknown emoji"
            else -> tags
        }
    }

    private fun emojiOf(tags: String): Emoji? {
        if (tags.isEmpty()) return null
        val emojis = StoreStream.getEmojis()
        val id = tags.toLongOrNull()
        if (id != null) return StoreEmoji.`access$getCustomEmojiStore$p`(emojis).allGuildEmoji[guildId]?.get(id)
        return emojis.unicodeEmojiSurrogateMap[tags] ?: emojis.unicodeEmojisNamesMap[tags]
    }

    private fun pickEmoji() {
        val manager = fragments() ?: return
        val listener = object : EmojiPickerListener {
            override fun onEmojiPicked(emoji: Emoji) {
                when (emoji) {
                    is ModelEmojiCustom -> tags = emoji.id.toString()
                    is ModelEmojiUnicode -> tags = emoji.surrogates
                }
                showEmoji()
            }
        }
        EmojiPickerNavigator.launchBottomSheet(manager, listener, EmojiPickerContextType.Guild(guildId), null)
    }

    // endregion

    // region saving

    private fun save() {
        readInputs()
        if (sending) return
        StickerRules.problem(name, description, tags)?.let { return Utils.showToast(it) }
        if (sticker == null) return create()
        if (!isChanged()) return leave()
        val body = JSONObject().put("name", name).put("tags", tags).put("description", description)
        send("PATCH", sticker, body) { response ->
            onDone(ServerSticker.read(JSONObject(response), sticker.author))
            Utils.showToast("Sticker saved")
        }
    }

    private fun create() {
        val picked = file ?: return
        val context = linearLayout.context.applicationContext
        setSending(true)
        ServerPages.load(
            { ServerSticker.read(picked.upload(context, guildId, name, description, tags), StickersPage.me()) },
            { made ->
                setSending(false)
                onDone(made)
                Utils.showToast("Sticker created")
                if (open) leave()
            },
            { e ->
                setSending(false)
                logger.warn("Couldn't create a sticker", e)
                Utils.showToast(e.message ?: "Something went wrong", true)
            },
        )
        Utils.showToast("Uploading…")
    }

    private fun addDelete(context: Context, sticker: ServerSticker) {
        val title = words(context, "guild_settings_action_filter_sticker_delete", "Delete Sticker")
        val button = UpdaterUi.button(context, title, UpdaterUi.Kind.RED) {
            confirm("Delete this sticker?", "\"${sticker.name}\" will be gone for good.") {
                send("DELETE", sticker, JSONObject()) {
                    onDone(null)
                    Utils.showToast("Sticker deleted")
                }
            }
        }
        val side = ThemeUi.dp(context, 12)
        addView(button)
        button.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ThemeUi.dp(context, 44))
            .apply { setMargins(side, ThemeUi.dp(context, 8), side, ThemeUi.dp(context, 8)) }
    }

    /** Closes the page once it worked. */
    private fun send(method: String, sticker: ServerSticker, body: JSONObject, worked: (String) -> Unit) {
        if (sending) return
        setSending(true)
        val context = linearLayout.context
        val path = "/guilds/$guildId/stickers/${sticker.id}"
        CaptchaRequests.send({ ChannelListParts.activityOf(context) }, logger, path, method, body) { response, problem ->
            setSending(false)
            if (response == null) {
                Utils.showToast(problem ?: "Something went wrong", true)
            } else {
                worked(response)
                if (open) leave()
            }
        }
    }

    private fun setSending(now: Boolean) {
        sending = now
        save?.isEnabled = !now
    }

    // endregion

    /** Not `close()`, which goes back like the user does and would ask about unsaved changes. */
    private fun leave() {
        ChannelListParts.activityOf(linearLayout.context)?.finish()
    }

    private fun askToDiscard() {
        val context = linearLayout.context
        confirm(
            words(context, "discard_changes", "Discard unsaved changes?"),
            words(context, "discard_changes_description", "You have unsaved changes, are you sure you want to discard them?"),
        ) { leave() }
    }

    private fun fragments() = ChannelListParts.activityOf(linearLayout.context)?.supportFragmentManager

    private fun confirm(title: String, about: String, then: () -> Unit) {
        val manager = fragments() ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle(title)
            .setDescription(about)
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                then()
            }
            .show(manager, "StickerConfirm")
    }

    private companion object {
        const val PICTURE = 160
    }
}
