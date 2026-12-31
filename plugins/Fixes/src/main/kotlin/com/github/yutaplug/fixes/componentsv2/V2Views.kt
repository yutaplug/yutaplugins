package com.github.yutaplug.fixes.componentsv2

import android.content.Context
import android.text.format.Formatter
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.utils.GsonUtils
import com.aliucord.utils.GsonUtils.fromJson
import com.discord.api.botuikit.ActionRowComponent
import com.discord.api.botuikit.Component
import com.discord.api.botuikit.SelectItem
import com.discord.api.message.embed.EmbedType
import com.discord.embed.RenderableEmbedMedia
import com.discord.api.message.attachment.MessageAttachment
import com.discord.api.message.attachment.MessageAttachmentType
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.utilities.embed.EmbedResourceUtils
import com.discord.utilities.images.MGImages
import b.f.g.e.v as FitCenter
import com.discord.utilities.textprocessing.DiscordParser
import com.discord.utilities.textprocessing.MessagePreprocessor
import com.discord.utilities.textprocessing.MessageRenderContext
import com.discord.utilities.uri.UriHandler
import com.discord.utilities.view.text.SimpleDraweeSpanTextView
import com.discord.widgets.botuikit.BotComponentExperiments
import com.discord.widgets.botuikit.ComponentChatListState
import com.discord.widgets.botuikit.ComponentExperiments
import com.discord.widgets.botuikit.ComponentStateMapper
import com.discord.widgets.botuikit.views.ComponentActionListener
import com.discord.widgets.chat.list.InlineMediaView
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapter
import com.discord.widgets.media.WidgetMedia
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.embedplayer.VideoViewer
import com.github.yutaplug.fixes.mediadownload.DownloadButton
import com.github.yutaplug.fixes.mediadownload.MediaKind
import com.github.yutaplug.fixes.newerfont.ChatText
import com.github.yutaplug.fixes.tabletlayout.DockedPanels
import org.json.JSONArray
import org.json.JSONObject

/** Builds the views of a message's Components v2, from 126.21's own layouts (embed card, message text, file card). */
internal class V2Views(
    private val adapter: WidgetChatListAdapter,
    // Where button and select taps go (link buttons open their link themselves).
    private val clicks: ComponentActionListener,
    private val guildId: Long,
    private val attachments: List<MessageAttachment>?,
    private val context: Context,
    /** Room the message itself takes off the row (the bar beside a forward). */
    private val indent: Int = 0,
    private val messageId: Long = 0L,
    /** Where a tap on an overflow menu's action goes: its index and custom id. */
    private val onMenuAction: ((Int, String) -> Unit)? = null,
) {
    private val inflater = LayoutInflater.from(context)

    /** Buttons in sections and containers get indexes of their own, after the message's top-level ones. */
    private var nextIndex = 1000

    /** The message's collapsibles are numbered, to remember which of their items are open. */
    private var nextCollapsible = 0

    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun build(json: JSONObject): View? {
        val view = when (json.optInt("type")) {
            ACTION_ROW -> actionRow(json)
            SECTION -> section(json)
            TEXT_DISPLAY -> text(json.optString("content"))
            THUMBNAIL -> thumbnail(json)
            MEDIA_GALLERY -> gallery(json)
            FILE -> file(json)
            SEPARATOR -> separator(json)
            CONTAINER -> container(json)
            BUTTON, OVERFLOW_MENU -> button(json)
            COLLAPSIBLE -> collapsible(json)
            CHECKPOINT_CARD -> checkpointCard(json)
            else -> null // the newer selects: not drawn yet
        }
        view?.tag = view?.tag ?: OURS
        return view
    }

    // region components

    /** Markdown, as in a message: the message text view, filled by Discord's own message parser. */
    private fun text(content: String): View? {
        val holder = FrameLayout(context)
        inflater.inflate(Utils.getResId("widget_chat_list_adapter_item_text", "layout"), holder, true)
        val view = holder.findViewById<SimpleDraweeSpanTextView>(Utils.getResId("chat_list_adapter_item_text", "id")) ?: return null
        detach(view)
        view.visibility = View.VISIBLE
        view.setPadding(0, 0, 0, 0)
        ChatText.active?.dressText(view)
        view.setDraweeSpanStringBuilder(parse(content))
        view.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return view
    }

    /** Up to three texts, with a thumbnail or a button beside them. */
    private fun section(json: JSONObject): View {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val texts = column()
        addAll(texts, json.optJSONArray("components"), gap = 4)
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        json.optJSONObject("accessory")?.let { build(it) }?.let { accessory ->
            detach(accessory)
            // A thumbnail keeps its size; a button wraps its content.
            val params = accessory.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.marginStart = dp(12)
            params.gravity = Gravity.TOP
            row.addView(accessory, params)
        }
        return row
    }

    private fun thumbnail(json: JSONObject): View? {
        val media = json.optJSONObject("media") ?: return null
        val image = image(media, json.optString("description"))
        image.setAspectRatio(1f)
        val view = withPlayButton(image, media)
        val size = dp(thumbnailSize(json.optInt("size", 0)))
        view.layoutParams = LinearLayout.LayoutParams(size, size)
        return view
    }

    /**
     * A thumbnail's size in dp, as newer Discord has it: large, medium or small, where the responsive ones (large is
     * the default) are a size smaller unless the chat is wide (a tablet) and boxes don't take much of that away.
     */
    private fun thumbnailSize(size: Int): Int {
        val density = context.resources.displayMetrics.density
        val wide = chatWidth() / density > 480 && availableWidth() / density >= 440
        return when (size) {
            1 -> 85
            2 -> if (wide) 60 else 40
            3 -> 60
            4 -> 40
            else -> if (wide) 85 else 60
        }
    }

    /** 1 to 10 pictures or videos, in rows of up to three. */
    private fun gallery(json: JSONObject): View? {
        val items = json.optJSONArray("items") ?: return null
        val count = items.length()
        if (count == 0) return null
        val grid = column()
        // Like an attachment: no wider than MAX_MEDIA_DP, and a single picture no taller than MAX_MEDIA_HEIGHT_DP.
        val width = Math.min(availableWidth(), dp(MAX_MEDIA_DP))
        grid.layoutParams = LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        var index = 0
        for (perRow in rowSizes(count)) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            var k = 0
            while (k < perRow && index < count) {
                val item = items.optJSONObject(index++) ?: continue
                val media = item.optJSONObject("media") ?: continue
                val description = item.optString("description")
                // A single item keeps its own shape, so nothing is cropped (like current Discord, also for wide
                // banners); several share the row as squares.
                val aspect = if (perRow == 1) aspectOf(media) else 1f
                val tileWidth = if (perRow == 1) {
                    Math.min(width, (dp(MAX_MEDIA_HEIGHT_DP) * aspect).toInt())
                } else {
                    (width - (perRow - 1) * dp(4)) / perRow
                }
                val video = inlineVideo(media, description, tileWidth, (tileWidth / aspect).toInt())
                val tile: View
                val params: LinearLayout.LayoutParams
                if (video != null) {
                    tile = video
                    DownloadButton.show(video, MediaKind.EMBED_VIDEO, urlOf(media), null, tileWidth, (tileWidth / aspect).toInt())
                    params = video.layoutParams as LinearLayout.LayoutParams
                } else {
                    val image = image(media, description)
                    image.setAspectRatio(aspect)
                    // Fresco's default (center-crop) zoomed in on a picture whose box isn't exactly its shape.
                    if (perRow == 1) MGImages.setScaleType(image, FitCenter.l)
                    tile = withDownloadButton(withPlayButton(image, media), media, tileWidth, (tileWidth / aspect).toInt())
                    params = if (perRow == 1) {
                        LinearLayout.LayoutParams(tileWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
                    } else {
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                }
                if (k > 0) params.marginStart = dp(4)
                line.addView(tile, params)
                k++
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (grid.childCount > 0) params.topMargin = dp(4)
            grid.addView(line, params)
        }
        return grid
    }

    /** An attached file, as Discord's own attachment card. */
    private fun file(json: JSONObject): View? {
        val media = json.optJSONObject("file") ?: return null
        val attachment = attachmentFor(media.optString("url"))
        val name = json.optString("name").ifEmpty { attachment?.let { field<String>(it, "filename") } ?: "file" }
        val size = json.optLong("size", attachment?.let { field<Long>(it, "size") } ?: 0L)
        val url = urlOf(media)

        val holder = FrameLayout(context)
        inflater.inflate(Utils.getResId("widget_chat_list_adapter_item_attachment", "layout"), holder, true)
        val card = holder.findViewById<View>(Utils.getResId("chat_list_item_attachment_card", "id")) ?: return null
        detach(card)
        card.visibility = View.VISIBLE
        card.findViewById<ImageView>(Utils.getResId("chat_list_item_attachment_icon", "id"))
            ?.setImageResource(EmbedResourceUtils.INSTANCE.getFileDrawable(name))
        card.findViewById<TextView>(Utils.getResId("chat_list_item_attachment_name", "id"))?.text = name
        card.findViewById<TextView>(Utils.getResId("chat_list_item_attachment_description", "id"))?.text =
            if (size > 0) Formatter.formatShortFileSize(context, size) else ""
        val open = View.OnClickListener { v -> if (url != null) UriHandler.INSTANCE.handle(v.context, url, false, false, null) }
        card.setOnClickListener(open)
        card.findViewById<View>(Utils.getResId("chat_list_item_attachment_download", "id"))?.setOnClickListener(open)
        card.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return card
    }

    /** Space between components: 8 or 16dp around a line, or twice that without it (as the docs describe). */
    private fun separator(json: JSONObject): View {
        val gap = dp(if (json.optInt("spacing", 1) == 2) 16 else 8)
        if (json.optBoolean("divider", true)) return line(gap / 2)
        return View(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, gap * 2)
            tag = SEPARATOR_TAG
        }
    }

    /** A thin line with [margin] above and below it. */
    private fun line(margin: Int): View = View(context).apply {
        setBackgroundColor(ColorCompat.getThemedColor(context, Utils.getResId("colorBackgroundModifierAccent", "attr")))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = margin
            bottomMargin = margin
        }
        tag = SEPARATOR_TAG
    }

    /** A box around components with an optional colored bar: Discord's embed card and its side bar. */
    private fun container(json: JSONObject): View? {
        val (card, bar) = embedCard() ?: return null

        val inside = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        if (bar != null) {
            if (json.has("accent_color") && !json.isNull("accent_color")) {
                bar.setBackgroundColor(0xFF000000.toInt() or json.optInt("accent_color"))
                inside.addView(bar, LinearLayout.LayoutParams(dp(3), ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }
        val content = column()
        content.setPadding(dp(12), dp(12), dp(12), dp(12))
        inBox(boxed + dp(3 + 24)) { addAll(content, json.optJSONArray("components"), gap = 8) }
        inside.addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(inside, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card
    }

    /** Discord's embed card, emptied and off the screen's edge, and its side bar (not in the card). */
    private fun embedCard(): Pair<ViewGroup, View?>? {
        val holder = FrameLayout(context)
        inflater.inflate(Utils.getResId("widget_chat_list_adapter_item_embed", "layout"), holder, true)
        val card = holder.findViewById<ViewGroup>(Utils.getResId("chat_list_item_embed_container_card", "id")) ?: return null
        val bar = holder.findViewById<View>(Utils.getResId("chat_list_item_embed_divider", "id"))
        detach(card)
        card.removeAllViews()
        bar?.let { detach(it) }
        card.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            val end = Utils.getResId("chat_cell_horizontal_spacing_padding", "dimen")
            marginEnd = if (end != 0) context.resources.getDimensionPixelSize(end) else dp(16)
        }
        return Pair(card, bar)
    }

    /**
     * Items that open and close ([Collapsibles]), with a line between them. In a box of their own (the embed card),
     * or as part of the container they're in, like newer Discord.
     */
    private fun collapsible(json: JSONObject): View? {
        val items = json.optJSONArray("items") ?: return null
        val number = nextCollapsible++
        val content = column()
        val inContainer = boxed > 0
        val inside = if (inContainer) boxed else dp(2 * 16)
        var index = 0
        while (index < items.length()) {
            val at = index++
            val item = items.optJSONObject(at) ?: continue
            if (content.childCount > 0) content.addView(line(dp(8)))
            val key = Collapsibles.key(messageId, number, at, item.optString("label"))
            content.addView(
                Collapsibles.item(context, item, key) { panel ->
                    // Also run later, by a tap, when the box isn't being built anymore.
                    inBox(inside) { addAll(panel, item.optJSONArray("components"), gap = 8) }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        if (inContainer) return content
        val card = embedCard()?.first ?: return null
        content.setPadding(dp(16), dp(16), dp(16), dp(16))
        card.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card
    }

    /** A shared Checkpoint (yearly recap), as an embed card ([CheckpointCard]), off the screen's edge like embeds. */
    private fun checkpointCard(json: JSONObject): View? {
        val card = CheckpointCard(context).build(json) ?: return null
        (card.layoutParams as? LinearLayout.LayoutParams)?.let { params ->
            val end = Utils.getResId("chat_cell_horizontal_spacing_padding", "dimen")
            params.marginEnd = if (end != 0) context.resources.getDimensionPixelSize(end) else dp(16)
        }
        return card
    }

    /** A row of buttons and selects inside a container: Discord's own action row view. */
    private fun actionRow(json: JSONObject): View? {
        val component = GsonUtils.gsonRestApi.fromJson(json.toString(), Component::class.java) as? ActionRowComponent ?: return null
        return discordView(component)
    }

    /** A button or overflow menu beside a section's text: Discord's own button. */
    private fun button(json: JSONObject): View? {
        val row = JSONObject().put("type", ACTION_ROW).put("components", JSONArray().put(json))
        return actionRow(row)
    }

    private fun discordView(component: ActionRowComponent): View? {
        val storeState = ComponentChatListState.ComponentStoreState(null, null, true)
        val mapped = ComponentStateMapper.INSTANCE.processComponentsToMessageComponents(listOf(component), storeState, experiments(), true)
        val messageComponent = mapped.firstOrNull() ?: return null
        val provider = adapter.botUiComponentProvider
        val offset = nextIndex
        nextIndex += 100
        val view = provider.getConfiguredComponentView(Offset(clicks, offset), messageComponent, FrameLayout(context), 0) as? View
        view?.tag = OURS
        if (view != null) addMenus(view, component)
        return view
    }

    /**
     * Puts [row]'s overflow menus between the buttons in [rowView], Discord's view for it: Discord keeps them (as
     * [V2Component]s), but has no view for them.
     */
    fun addMenus(rowView: View, row: ActionRowComponent) {
        if (!hasMenu(row)) return
        val buttons = rowView.findViewById<ViewGroup>(Utils.getResId("action_row_component_view_group", "id")) ?: return
        var place = 0
        for (item in row.b()) {
            if (item !is V2Component) {
                place++
            } else if (item.kind == OVERFLOW_MENU) {
                val button = menuButton(JSONObject(item.json)) ?: continue
                buttons.addView(button, Math.min(place++, buttons.childCount))
            }
        }
    }

    /** The "..." button: Discord's link button without a label, with three dots for its link arrow. */
    private fun menuButton(menu: JSONObject): View? {
        val link = JSONObject().put("type", BUTTON).put("style", 5).put("url", "https://discord.com")
        val row = button(link) ?: return null
        val buttons = row.findViewById<ViewGroup>(Utils.getResId("action_row_component_view_group", "id"))
        val view = buttons?.getChildAt(0) as? ViewGroup ?: return null
        buttons.removeView(view)
        view.findViewById<ImageView>(Utils.getResId("link_icon", "id"))?.apply {
            setImageResource(Utils.getResId("ic_more_primary100_24dp", "drawable"))
            setColorFilter(0xFFFFFFFF.toInt())
            // Discord's own dots are above each other.
            rotation = 90f
        }
        val index = nextIndex++
        // The button itself is the layout's first view; the rest is drawn over it.
        view.getChildAt(0).apply {
            contentDescription = "More actions"
            setOnClickListener {
                OverflowMenuSheet(menu) { customId -> onMenuAction?.invoke(index, customId) }
                    .show(adapter.fragmentManager, "FixesOverflowMenu")
            }
        }
        return view
    }

    // endregion

    // region helpers

    /** The width that the boxes around the views being built take away, with their bars and padding. */
    private var boxed = 0

    /** Runs [build] as inside boxes that take [width] away. */
    private fun inBox(width: Int, build: () -> Unit) {
        val before = boxed
        boxed = width
        try {
            build()
        } finally {
            boxed = before
        }
    }

    /** The width the views being built can use: the chat row's, minus the boxes they're in. */
    private fun availableWidth(): Int = Math.max(dp(100), chatWidth() - boxed)

    /** The width of a message in the chat. */
    private fun chatWidth(): Int {
        val res = context.resources
        fun dimen(name: String): Int {
            val id = Utils.getResId(name, "dimen")
            return if (id != 0) res.getDimensionPixelSize(id) else 0
        }
        return DockedPanels.chatWidth(res) - dimen("uikit_guideline_chat") - dimen("chat_cell_horizontal_spacing_padding") - indent
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun addAll(parent: LinearLayout, list: JSONArray?, gap: Int) {
        list ?: return
        var i = 0
        while (i < list.length()) {
            val json = list.optJSONObject(i++) ?: continue
            val view = build(json) ?: continue
            detach(view)
            val params = view.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val previous = if (parent.childCount > 0) parent.getChildAt(parent.childCount - 1) else null
            // Separators bring their own spacing.
            if (previous != null && view.tag != SEPARATOR_TAG && previous.tag != SEPARATOR_TAG) params.topMargin = dp(gap)
            parent.addView(view, params)
            // Without a box of its own, a collapsible ends with a line, unless the bot put one there.
            if (json.optInt("type") == COLLAPSIBLE) {
                val next = list.optJSONObject(i)
                if (next != null && next.optInt("type") != SEPARATOR) parent.addView(line(dp(8)))
            }
        }
    }

    private fun image(media: JSONObject, description: String): SimpleDraweeView {
        val image = SimpleDraweeView(context)
        val url = urlOf(media)
        // A video can't be drawn as a picture (the box stayed empty); Discord's media proxy gives a frame of it instead.
        if (url != null) MGImages.setImage(image, if (isVideo(media, url)) videoFrame(url) else url)
        MGImages.setRoundingParams(image, dp(4).toFloat(), false, null, null, null)
        if (description.isNotEmpty() && description != "null") image.contentDescription = description
        image.setOnClickListener { v -> openMedia(v.context, media) }
        return image
    }

    private fun isVideo(media: JSONObject, url: String): Boolean {
        val type = media.optString("content_type")
        if (type.startsWith("video")) return true
        if (type.startsWith("image")) return false
        val name = url.substringBefore('?').substringAfterLast('/').lowercase()
        return VIDEO_EXTENSIONS.any { name.endsWith(it) }
    }

    /** A still of the video from Discord's media proxy, as Discord's own video previews load them. */
    private fun videoFrame(url: String): String = url + (if (url.contains('?')) "&" else "?") + "format=webp"

    /**
     * A video that plays right in the chat, in Discord's own inline player (the one video attachments use): its play
     * button plays it in place, and tapping anywhere else opens it in the media viewer. Null when [media] isn't a
     * video, or the user turned off showing attachments inline (it's then a picture that opens the viewer).
     */
    private fun inlineVideo(media: JSONObject, description: String, width: Int, height: Int): FrameLayout? {
        val url = urlOf(media) ?: return null
        if (!isVideo(media, url) || !StoreStream.getUserSettings().getIsAttachmentMediaInline()) return null
        val holder = FrameLayout(context)
        inflater.inflate(Utils.getResId("widget_chat_list_adapter_item_attachment", "layout"), holder, true)
        val player = holder.findViewById<InlineMediaView>(Utils.getResId("chat_list_item_attachment_inline_media", "id"))
            ?: return null
        detach(player)
        player.visibility = View.VISIBLE
        player.radius = dp(4).toFloat()
        // Set before the player sizes itself: it resizes the params it already has.
        player.layoutParams = LinearLayout.LayoutParams(width, height)
        // No preview is handed to the player: it would add its size parameters after the link's own query (signed
        // links have one) and break it. The media proxy's still frame goes in its preview view instead, and stays.
        player.findViewById<SimpleDraweeView>(Utils.getResId("inline_media_image_preview", "id"))?.let { preview ->
            MGImages.setImage(preview, videoFrame(url))
            if (description.isNotEmpty() && description != "null") preview.contentDescription = description
        }
        try {
            playerTag.set(player, PLAYER_TAG)
            showInPlayer.invoke(player, null, url, EmbedType.VIDEO, width, height, PLAYER_TAG, false)
        } catch (e: Throwable) {
            return null
        }
        player.setOnClickListener { v -> openMedia(v.context, media) }
        return player
    }

    /** [image], with Discord's video play button over it when it's a video (the one inline videos show). */
    private fun withPlayButton(image: SimpleDraweeView, media: JSONObject): View {
        val url = urlOf(media) ?: return image
        if (!isVideo(media, url)) return image
        val frame = FrameLayout(context)
        frame.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val sizeId = Utils.getResId("embed_play_button_width", "dimen")
        val size = if (sizeId != 0) context.resources.getDimensionPixelSize(sizeId) else dp(40)
        // Not clickable, so taps go through to the picture, which opens the video.
        val play = ImageView(context).apply {
            setBackgroundResource(Utils.getResId("drawable_circle_primary_900", "drawable"))
            setImageResource(Utils.getResId("ic_play_arrow_24dp", "drawable"))
            setColorFilter(0xFFFFFFFF.toInt())
            scaleType = ImageView.ScaleType.FIT_XY
            alpha = 0.6f
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        frame.addView(play, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        return frame
    }

    /** [tile] with the "Download button on media" fix's button over it, while that's on for its kind. */
    private fun withDownloadButton(tile: View, media: JSONObject, width: Int, height: Int): View {
        val url = urlOf(media) ?: return tile
        val kind = if (media.optString("content_type") == "image/gif") MediaKind.GIF else MediaKind.ofEmbed(url, isVideo(media, url))
        if (kind !in DownloadButton.shownOn) return tile
        val frame = tile as? FrameLayout ?: FrameLayout(context).apply {
            addView(tile, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        DownloadButton.show(frame, kind, url, null, width, height)
        return frame
    }

    /** Opens a picture or video in Discord's media viewer, as an attachment of the message. */
    private fun openMedia(context: Context, media: JSONObject) {
        val url = urlOf(media) ?: return
        try {
            val raw = media.optString("url")
            val existing = attachmentFor(raw)
            // Discord tells an attachment's kind by its link, and showed a picture for videos whose link has no `.mp4`.
            if (isVideo(media, url) && existing?.e() != MessageAttachmentType.VIDEO) {
                val width = media.optInt("width").takeIf { it > 0 }
                val height = media.optInt("height").takeIf { it > 0 }
                val title = url.substringBefore('?').substringAfterLast('/')
                VideoViewer.open(context, title, if (raw.startsWith("http")) raw else url, url, videoFrame(url), width, height)
                return
            }
            val attachment = existing ?: run {
                var name = url.substringBefore('?').substringAfterLast('/')
                if (!name.contains('.')) name += if (media.optString("content_type").startsWith("video")) ".mp4" else ".png"
                val json = JSONObject()
                    .put("id", media.optString("id", "0").ifEmpty { "0" })
                    .put("filename", name)
                    .put("url", media.optString("url"))
                    .put("proxy_url", url)
                    .put("size", 0)
                if (media.has("width")) json.put("width", media.optInt("width"))
                if (media.has("height")) json.put("height", media.optInt("height"))
                GsonUtils.gsonRestApi.fromJson(json.toString(), MessageAttachment::class.java)
            }
            mediaCompanion.launch(context, attachment)
        } catch (e: Throwable) {
            UriHandler.INSTANCE.handle(context, url, false, false, null)
        }
    }

    /** The media's URL to load: Discord's proxy, or the attachment it points to (`attachment://name`). */
    private fun urlOf(media: JSONObject): String? {
        val raw = media.optString("url")
        attachmentFor(raw)?.let { a -> return field<String>(a, "proxyUrl") ?: field<String>(a, "url") }
        val proxy = media.optString("proxy_url")
        return when {
            proxy.isNotEmpty() && proxy != "null" -> proxy
            raw.startsWith("http") -> raw
            else -> null
        }
    }

    private fun attachmentFor(url: String): MessageAttachment? {
        if (!url.startsWith("attachment://")) return null
        val name = url.removePrefix("attachment://")
        // Original file names changes `filename`; the file's link still ends with the name Discord gave it.
        return attachments?.firstOrNull {
            field<String>(it, "filename") == name ||
                field<String>(it, "url")?.substringBefore('?')?.substringAfterLast('/') == name
        }
    }

    /**
     * [media]'s width / height (16:9 when it has no size). Only extremes are limited (1:20 to 20:1): a tighter limit
     * (it was 1:4 to 4:1) made a wide banner's box taller than the picture, so it was shown zoomed in.
     */
    private fun aspectOf(media: JSONObject): Float {
        val w = media.optInt("width", 0)
        val h = media.optInt("height", 0)
        if (w <= 0 || h <= 0) return 16f / 9f
        return Math.max(0.05f, Math.min(20f, w.toFloat() / h))
    }

    /** How many items go in each row: rows of up to three, a single wide one first when it doesn't divide evenly. */
    private fun rowSizes(count: Int): List<Int> = when (count) {
        1 -> listOf(1)
        2 -> listOf(2)
        3 -> listOf(1, 2)
        4 -> listOf(2, 2)
        5 -> listOf(2, 3)
        6 -> listOf(3, 3)
        7 -> listOf(1, 3, 3)
        8 -> listOf(2, 3, 3)
        9 -> listOf(3, 3, 3)
        else -> listOf(1, 3, 3, 3)
    }

    private fun parse(content: String) = markdown(context, content, guildId)

    private fun detach(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(target: Any, name: String): T? = try {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target) as T?
    } catch (_: Throwable) {
        null
    }

    // endregion

    /** Sends clicks on to the row (which sends the interaction), with this view's own indexes. */
    private class Offset(private val row: ComponentActionListener, private val offset: Int) : ComponentActionListener {
        override fun onButtonComponentClick(i: Int, str: String) = row.onButtonComponentClick(offset + i, str)

        override fun onSelectComponentClick(
            i: Int,
            str: String,
            str2: String?,
            list: List<SelectItem>,
            list2: List<SelectItem>,
            i2: Int,
            i3: Int,
            z2: Boolean,
        ) = row.onSelectComponentClick(offset + i, str, str2, list, list2, i2, i3, z2)
    }

    companion object {
        /** Tags views built here (spacing between them is added by the row). */
        const val OURS = "fixes.componentsV2"
        private const val SEPARATOR_TAG = "fixes.componentsV2.separator"
        private const val MAX_MEDIA_DP = 400
        private const val MAX_MEDIA_HEIGHT_DP = 300
        private val VIDEO_EXTENSIONS = listOf(".mp4", ".mov", ".webm", ".m4v", ".mkv")

        const val ACTION_ROW = 1
        const val BUTTON = 2
        const val SECTION = 9
        const val TEXT_DISPLAY = 10
        const val THUMBNAIL = 11
        const val MEDIA_GALLERY = 12
        const val FILE = 13
        const val SEPARATOR = 14
        const val CONTAINER = 17
        const val CHECKPOINT_CARD = 20
        const val COLLAPSIBLE = 24
        const val OVERFLOW_MENU = 25
        const val MENU_ACTION = 26

        fun hasMenu(row: ActionRowComponent): Boolean = row.b().any { it is V2Component && it.kind == OVERFLOW_MENU }

        private val experimentsCompanion by lazy {
            BotComponentExperiments::class.java.getField("Companion").get(null) as BotComponentExperiments.Companion
        }

        /** What Discord's player logs its videos as (it names attachments' the same way). */
        private const val PLAYER_TAG = "InlineMediaView: attachment"

        /** InlineMediaView's own entry (what `updateUIWithAttachment` calls), which can be given no preview. */
        private val showInPlayer by lazy {
            InlineMediaView::class.java.getDeclaredMethod(
                "diffViewParamsAndUpdateEmbed",
                RenderableEmbedMedia::class.java,
                String::class.java,
                EmbedType::class.java,
                Int::class.javaObjectType,
                Int::class.javaObjectType,
                String::class.java,
                Boolean::class.javaPrimitiveType,
            ).apply { isAccessible = true }
        }

        /** The tag the player reuses when it redraws itself (on scroll back, resume, or the video's end). */
        private val playerTag by lazy {
            InlineMediaView::class.java.getDeclaredField("featureTag").apply { isAccessible = true }
        }

        private val mediaCompanion by lazy { WidgetMedia::class.java.getField("Companion").get(null) as WidgetMedia.Companion }

        fun experiments(): ComponentExperiments = experimentsCompanion.get(StoreStream.getExperiments())

        /** Markdown as in a message (mentions, emoji, links), through Discord's own message parser. */
        fun markdown(context: Context, content: String, guildId: Long): com.facebook.drawee.span.DraweeSpanStringBuilder {
            val me = StoreStream.getUsers().me?.id ?: 0L
            val roles = StoreStream.getGuilds().roles[guildId] ?: emptyMap()
            val render = MessageRenderContext(
                context,
                me,
                true,
                HashMap(),
                StoreStream.getChannels().channelNames,
                roles,
                Utils.getResId("colorTextLink", "attr"),
                { c: Context, url: String, _: String? -> UriHandler.INSTANCE.handle(c, url, false, false, null) },
            )
            val preprocessor = MessagePreprocessor(me, emptyList(), emptyList(), false, null)
            return DiscordParser.parseChannelMessage(context, content, render, preprocessor, DiscordParser.ParserOptions.ALLOW_MASKED_LINKS, false)
        }
    }
}
