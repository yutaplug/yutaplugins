package com.github.yutaplug.fixes.imagedescriptions

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.fragment.app.FragmentActivity
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.entities.RNMessage
import com.aliucord.fragments.InputDialog
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.message.attachment.MessageAttachment
import com.discord.api.message.attachment.MessageAttachmentType
import com.discord.restapi.RestAPIParams
import com.discord.utilities.attachments.AttachmentUtilsKt
import com.discord.utilities.rest.SendUtils
import com.discord.widgets.chat.input.attachments.AttachmentBottomSheet
import com.discord.widgets.chat.list.InlineMediaView
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemEmbed
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.EmbedEntry
import com.github.yutaplug.fixes.Fix
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.internal.bind.ReflectiveTypeAdapterFactory
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import com.lytefast.flexinput.model.Attachment
import de.robv.android.xposed.XposedBridge
import com.github.yutaplug.fixes.GsonFields
import com.github.yutaplug.fixes.audioplayer.VoiceDetails
import com.github.yutaplug.fixes.parsedExtras
import org.json.JSONArray
import org.json.JSONObject
import java.io.StringReader
import java.io.StringWriter
import java.lang.reflect.Field
import java.lang.reflect.Member
import java.util.Collections
import java.util.WeakHashMap

/**
 * Image descriptions (alt text), as in newer Discord:
 * - an image that has one gets an "ALT" tag; tapping it shows the description, and screen readers read it instead
 *   of "Image";
 * - in the chat box, an image's menu has "Edit image description" (up to 1024 characters), sent with the image.
 *
 * 126.21's attachment has no `description`, so reading one drops it: this reads it from the JSON first, and writes it
 * back into Discord's message cache. Files are sent by Aliucord's UploadSize core plugin through Aliucord's Http, so
 * the descriptions are put into that request.
 */
internal class AltText :
    Fix(
        "ImageDescriptions",
        "Image descriptions",
        "Shows image descriptions (ALT) on images and lets you add one to images you send, like newer Discord.",
    ) {
    private val gson = Gson()

    /**
     * Received attachments' descriptions, by attachment id. Not by the attachment: it compares by content, and
     * Original file names can still change its name after its description was read.
     */
    private val descriptions: MutableMap<Long, String> = parsedExtras(2000)

    /** Descriptions written for files in the chat box, by the file's URI. */
    private val drafts: MutableMap<String, String> = Collections.synchronizedMap(HashMap())

    /** Each message being sent: its files' descriptions in upload order, by nonce (kept for retries). */
    private val outgoing: MutableMap<String, List<String?>> = Collections.synchronizedMap(LinkedHashMap())

    /** Teaches Gson's attachment adapter the `description` field 126.21 doesn't have (see [GsonFields]). */
    private val json by lazy {
        GsonFields(logger, { names -> names.contains("filename") && names.contains("url") && names.contains("proxy_url") }) { fields ->
            fields["description"] = DescriptionField()
        }
    }

    private val tagId = View.generateViewId()

    override fun start(context: Context) {
        json.start(patcher)
        patchSending()
        addMenuRow()
        patchChat()
        patchEmbeds()
    }

    override fun stop(context: Context) {
        json.stop()
        descriptions.clear()
        drafts.clear()
        outgoing.clear()
    }

    // region received images

    // region embed images

    /**
     * An embed image's or thumbnail's alt text. Aliucord's installer adds a public `description` field to both
     * classes, so Gson fills it in by itself (and keeps it in Discord's message cache); it's read from there.
     */
    private fun embedDescription(media: Any?): String? {
        media ?: return null
        val field = embedDescriptionFields.getOrPut(media.javaClass) {
            try {
                media.javaClass.getField("description")
            } catch (_: Throwable) {
                null
            }
        } ?: return null
        return (field.get(media) as? String)?.takeIf { it.trim().isNotEmpty() }
    }

    private val embedDescriptionFields = HashMap<Class<*>, java.lang.reflect.Field?>()

    private val embedImageTagId = View.generateViewId()
    private val embedMediaTagId = View.generateViewId()
    private val embedThumbnailTagId = View.generateViewId()

    /** The ALT tag on an embed's picture: its large image, its inline media (image and GIF embeds) or its thumbnail. */
    private fun patchEmbeds() {
        val imageBoxId = Utils.getResId("embed_image_container", "id")
        val mediaId = Utils.getResId("embed_inline_media", "id")
        val thumbnailId = Utils.getResId("chat_list_item_embed_image_thumbnail", "id")
        val spoilerId = Utils.getResId("chat_list_item_embed_spoiler", "id")
        patcher.patch(
            WidgetChatListAdapterItemEmbed::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val item = (call.thisObject as WidgetChatListAdapterItemEmbed).itemView
                val embed = (call.args[1] as? EmbedEntry)?.embed
                val image = embedDescription(embed?.f())
                val thumbnail = embedDescription(embed?.h())
                val hidden = item.findViewById<View>(spoilerId)?.visibility == View.VISIBLE

                // The large image, in its rounded box: Discord's "preview image" there is the embed's image or, for
                // some embed types, its thumbnail.
                val box = item.findViewById<ViewGroup>(imageBoxId)
                showTag(box, embedImageTagId, (image ?: thumbnail).takeIf { !hidden && box?.visibility == View.VISIBLE }) { boxTag(it) }

                // Image and GIF embeds show their picture as inline media (from the image, or the thumbnail).
                val media = item.findViewById<View>(mediaId)
                val mediaFrame = media?.parent as? ConstraintLayout
                showTag(mediaFrame, embedMediaTagId, (image ?: thumbnail).takeIf { !hidden && media?.visibility == View.VISIBLE }) {
                    altTag(it as ConstraintLayout, media!!, embedMediaTagId)
                }

                // The small thumbnail beside the text.
                val small = item.findViewById<View>(thumbnailId)
                val smallFrame = small?.parent as? ConstraintLayout
                showTag(smallFrame, embedThumbnailTagId, thumbnail.takeIf { !hidden && small?.visibility == View.VISIBLE }) {
                    altTag(it as ConstraintLayout, small!!, embedThumbnailTagId)
                }
            },
        )
    }

    /** Shows the ALT tag [id] in [parent] for [said] (made with [make] the first time), or hides it. */
    private fun showTag(parent: ViewGroup?, id: Int, said: String?, make: (ViewGroup) -> TextView) {
        parent ?: return
        val existing = parent.findViewById<TextView>(id)
        if (said == null) {
            existing?.visibility = View.GONE
            return
        }
        val tag = existing ?: make(parent)
        tag.visibility = View.VISIBLE
        tag.bringToFront()
        tag.setOnClickListener { read(it.context, said) }
    }

    /** The ALT tag in the bottom corner of the embed's large image box (a card, so it sits above the image). */
    private fun boxTag(box: ViewGroup): TextView {
        val tag = menuView(box.context, "attachment_duration")
        val margins = tag.layoutParams as? ViewGroup.MarginLayoutParams
        tag.id = embedImageTagId
        tag.text = "ALT"
        tag.contentDescription = "Image description"
        tag.isFocusable = true
        val at = android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        at.gravity = android.view.Gravity.BOTTOM or android.view.Gravity.START
        if (margins != null) at.setMargins(margins.leftMargin, margins.topMargin, margins.rightMargin, margins.bottomMargin)
        box.addView(tag, at)
        return tag
    }

    // endregion

    /** A received attachment's `description`; also written back, since Discord's message cache on disk uses it. */
    private inner class DescriptionField : ReflectiveTypeAdapterFactory.a("description", true, true) {
        override fun a(reader: JsonReader, value: Any) {
            // Read as JSON text: Discord's Gson has JsonElement's accessors renamed.
            val raw = gson.d<JsonElement>(reader, JsonElement::class.java)?.toString() ?: return
            val file = value as? MessageAttachment ?: return
            if (raw == "null" || !raw.startsWith("\"")) return
            val text = JSONArray("[$raw]").optString(0)
            val id = VoiceDetails.idOf(file)
            if (id != 0L && text.trim().isNotEmpty()) descriptions[id] = text
        }

        override fun b(writer: JsonWriter, value: Any) {
            // H() is JsonWriter.value(String) in Discord's renamed Gson.
            writer.H(descriptions[VoiceDetails.idOf(value)] ?: return)
        }

        override fun c(value: Any) = descriptions[VoiceDetails.idOf(value)] != null
    }

    // endregion

    // region sending

    private fun Attachment<*>.key() = uri.toString()

    private fun patchSending() {
        // Compressing images makes new files, which take the old ones' descriptions.
        patcher.patch(
            SendUtils::class.java.getDeclaredMethod(
                "compressImageAttachments",
                Context::class.java,
                List::class.java,
                kotlin.jvm.functions.Function1::class.java,
            ),
            PreHook { call ->
                @Suppress("UNCHECKED_CAST")
                val before = (call.args[1] as List<Attachment<*>>).map { drafts.remove(it.key()) }
                val then = call.args[2] ?: return@PreHook
                call.args[2] = { after: List<Attachment<*>> ->
                    var index = 0
                    while (index < after.size && index < before.size) {
                        before[index]?.let { drafts[after[index].key()] = it }
                        index++
                    }
                    // Discord's own callback: by reflection, as a Kotlin cast fails on its renamed runtime.
                    then.javaClass.getMethod("invoke", Any::class.java).invoke(then, after)
                }
            },
        )
        // Which files a message uploads (those not sent as links), in order.
        patcher.patch(
            SendUtils::class.java.getDeclaredMethod(
                "getSendPayload",
                ContentResolver::class.java,
                RestAPIParams.Message::class.java,
                List::class.java,
            ),
            Hook { call ->
                val nonce = (call.args[1] as RestAPIParams.Message).nonce ?: return@Hook
                if (outgoing.containsKey(nonce)) return@Hook
                @Suppress("UNCHECKED_CAST")
                val files = call.args[2] as? List<Attachment<*>> ?: return@Hook
                val asLinks = AttachmentUtilsKt.extractLinks(files, call.args[0] as ContentResolver)
                val texts = files.filter { it !in asLinks }.map { drafts.remove(it.key()) }
                if (texts.all { it == null }) return@Hook
                outgoing[nonce] = texts
                while (outgoing.size > 50) outgoing.remove(outgoing.keys.first())
            },
        )
        // UploadSize's message request: each uploaded file gets its description.
        val nonce = RNMessage::class.java.getDeclaredField("nonce").apply { isAccessible = true }
        val uploadMessage = Class.forName("com.aliucord.coreplugins.UploadSize\$Companion\$MessagePayload")
        patcher.patch(
            Http.Request::class.java.getDeclaredMethod("executeWithJson", Gson::class.java, Any::class.java),
            PreHook { call ->
                val payload = call.args[1]
                if (!uploadMessage.isInstance(payload)) return@PreHook
                val texts = (nonce.get(payload) as? String)?.let { outgoing[it] } ?: return@PreHook
                val requestGson = call.args[0] as Gson
                val message = JSONObject(requestGson.m(payload))
                val files = message.optJSONArray("attachments") ?: return@PreHook
                if (files.length() != texts.size) {
                    logger.warn("A message's files changed while it was sent; its image descriptions are left out")
                    return@PreHook
                }
                var index = 0
                while (index < texts.size) {
                    texts[index]?.let { files.getJSONObject(index).put("description", it) }
                    index++
                }
                call.args[1] = requestGson.f(message.toString(), JsonElement::class.java)
            },
        )
        // ART may compile the short executeWithJson(Object) into UploadSize's hooks, skipping the hook above; those
        // run interpreted instead.
        val interpret = mutableListOf<Member>(Http.Request::class.java.getDeclaredMethod("executeWithJson", Any::class.java))
        for (way in listOf("before", "instead")) {
            // Kotlin numbers the classes of UploadSize's inlined hooks from 1.
            var n = 1
            var hookClass = uploadSizeHook(way, n)
            while (hookClass != null) {
                for (method in hookClass.declaredMethods) if (method.name.endsWith("HookedMethod")) interpret.add(method)
                n++
                hookClass = uploadSizeHook(way, n)
            }
        }
        interpret.filterNot { XposedBridge.deoptimizeMethod(it) }.forEach { logger.warn("Could not run $it interpreted") }
    }

    private fun uploadSizeHook(way: String, n: Int): Class<*>? = try {
        Class.forName("com.aliucord.coreplugins.UploadSize\$start\$\$inlined\$$way\$$n")
    } catch (_: ReflectiveOperationException) {
        null
    }

    // endregion

    // region chat box menu

    /** "Edit image description" in an image's menu in the chat box: a copy of its Remove row, above it. */
    private fun addMenuRow() {
        patcher.patch(
            AttachmentBottomSheet::class.java.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java),
            Hook { call ->
                val menu = call.thisObject as AttachmentBottomSheet
                val root = call.args[0] as View
                val file = menu.attachment ?: return@Hook
                if (AttachmentUtilsKt.isImage(file, root.context.contentResolver)) {
                    // Once other plugins added their rows, so this one goes last in the chain.
                    root.post { if (menu.view === root) addEditRow(menu, root, file) }
                }
            },
        )
    }

    private fun addEditRow(sheet: AttachmentBottomSheet, view: View, file: Attachment<*>) {
        val remove = view.findViewById<TextView>(Utils.getResId("attachment_remove_item", "id")) ?: return
        val rows = remove.parent as? ConstraintLayout ?: return
        val spoiler = view.findViewById<TextView>(Utils.getResId("attachment_mark_spoiler", "id"))
        val row = menuView(view.context, "attachment_remove_item")
        row.id = View.generateViewId()
        row.text = "Edit image description"
        // Remove is red; the other rows' color.
        spoiler?.let { row.setTextColor(it.textColors) }
        row.setOnClickListener { write(sheet, file) }
        val removeAt = remove.layoutParams as ConstraintLayout.LayoutParams
        val at = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        at.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
        at.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
        at.topToBottom = removeAt.topToBottom
        rows.addView(row, at)
        removeAt.topToBottom = row.id
        remove.layoutParams = removeAt
    }

    private fun write(sheet: AttachmentBottomSheet, file: Attachment<*>) {
        val key = file.key()
        val dialog = InputDialog()
        dialog.setTitle("Image description")
            .setDescription("Describe this image for people who use screen readers. Leave it empty to remove it.")
            .setPlaceholderText("Description")
            .setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            .setOnOkListener {
                val typed = dialog.input
                if (typed.trim().isNotEmpty()) drafts[key] = typed else drafts.remove(key)
                dialog.dismiss()
            }
        dialog.setOnDialogShownListener {
            dialog.inputLayout.editText?.apply {
                filters = arrayOf(InputFilter.LengthFilter(MAX_LENGTH))
                setSingleLine(false)
                setText(drafts[key] ?: "")
                setSelection(text.length)
            }
            dialog.okButton.text = "Save"
        }
        dialog.show(sheet.parentFragmentManager, "ImageDescription")
    }

    // endregion

    // region chat

    private fun patchChat() {
        val mediaId = Utils.getResId("chat_list_item_attachment_inline_media", "id")
        val previewId = Utils.getResId("inline_media_image_preview", "id")
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod(
                "configureUI",
                WidgetChatListAdapterItemAttachment.Model::class.java,
            ),
            Hook { call ->
                val shown = call.args[0] as WidgetChatListAdapterItemAttachment.Model
                val item = (call.thisObject as WidgetChatListAdapterItemAttachment).itemView
                val media = item.findViewById<InlineMediaView>(mediaId) ?: return@Hook
                val frame = media.parent as? ConstraintLayout ?: return@Hook
                val preview = media.findViewById<View>(previewId)
                val file = shown.attachmentEntry.attachment
                val said = descriptions[VoiceDetails.idOf(file)]
                val visible = !shown.isSpoilerHidden && media.visibility == View.VISIBLE
                if (said == null || !visible || file.e() != MessageAttachmentType.IMAGE) {
                    frame.findViewById<View>(tagId)?.visibility = View.GONE
                    preview?.contentDescription = media.context.getString(Utils.getResId("image", "string"))
                    return@Hook
                }
                val tag = frame.findViewById<TextView>(tagId) ?: altTag(frame, media)
                tag.visibility = View.VISIBLE
                tag.bringToFront()
                tag.setOnClickListener { read(it.context, said) }
                preview?.contentDescription = said
            },
        )
    }

    /** The "ALT" tag, in the corner of the image: the look of the length tag on videos in the chat box. */
    private fun altTag(frame: ConstraintLayout, media: View, id: Int = tagId): TextView {
        val tag = menuView(media.context, "attachment_duration")
        val margins = tag.layoutParams as? ViewGroup.MarginLayoutParams
        tag.id = id
        tag.text = "ALT"
        tag.contentDescription = "Image description"
        tag.isFocusable = true
        val at = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        at.startToStart = media.id
        at.bottomToBottom = media.id
        if (margins != null) at.setMargins(margins.leftMargin, margins.topMargin, margins.rightMargin, margins.bottomMargin)
        frame.addView(tag, at)
        // Above the image, which is raised.
        tag.elevation = media.elevation + tag.resources.getDimension(Utils.getResId("app_elevation", "dimen"))
        return tag
    }

    /** Shows a description in Aliucord's dialog, without its text box, selectable to copy. */
    private fun read(context: Context, text: String) {
        var current = context
        while (current !is FragmentActivity && current is ContextWrapper) current = current.baseContext
        val activity = current as? FragmentActivity ?: Utils.appActivity
        val dialog = InputDialog().setTitle("Image description").setDescription(text)
        dialog.setOnOkListener { dialog.dismiss() }
        dialog.setOnDialogShownListener {
            dialog.inputLayout.visibility = View.GONE
            dialog.cancelButton.visibility = View.GONE
            dialog.okButton.text = "Done"
            dialog.body.setTextIsSelectable(true)
        }
        dialog.show(activity.supportFragmentManager, "ImageDescriptionView")
    }

    /** A view of the chat box's file menu (`widget_attachment_bottom_sheet`), taken out with its style. */
    private fun menuView(context: Context, name: String): TextView {
        val menu = LayoutInflater.from(context).inflate(Utils.getResId("widget_attachment_bottom_sheet", "layout"), null, false)
        val view = menu.findViewById<TextView>(Utils.getResId(name, "id"))
        (view.parent as ViewGroup).removeView(view)
        return view
    }

    // endregion

    private companion object {
        /** Newer Discord's limit. */
        const val MAX_LENGTH = 1024    }
}
