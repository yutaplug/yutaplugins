package com.github.yutaplug.fixes.mediagroups

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.constraintlayout.solver.widgets.ConstraintWidget
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreStream
import com.discord.utilities.embed.EmbedResourceUtils
import com.discord.widgets.chat.list.InlineMediaView
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import com.github.yutaplug.fixes.forwardlook.ForwardLook
import java.util.WeakHashMap

/**
 * Media groups, like newer Discord: a message's images and videos are shown together as one grid instead of one under
 * another. Tapping one opens it with the others as thumbnails along the bottom, and you swipe between them. Spoilered
 * media stay covered in the grid (tap to reveal, like Discord's own) and in the thumbnails until seen. The grid can be
 * turned off, which leaves the chat as it was and keeps the swiping.
 */
internal class MediaGroupsFix :
    Fix(
        "MediaGroups",
        "Media groups",
        "Shows a message's images and videos together in a grid, like newer Discord. Opening one shows them all at " +
            "the bottom, and you can swipe between them. Works with spoilers.",
    ) {
    private val gridOption = FixOption(
        "mediaGroupsGrid",
        "Show them in a grid",
        "Turn it off to keep images and videos under each other, whole instead of cropped. Opening one still shows the " +
            "others at the bottom, and you can swipe between them.",
        true,
    )
    private val closeOption = FixOption(
        "mediaGroupsSwipeClose",
        "Swipe up or down to close",
        "Closes any image or video you opened, not only those in a group. While zoomed in, swiping moves around as usual.",
        true,
    )

    override val fixOptions get() = listOf(gridOption, closeOption)

    override val alsoReplaces get() = listOf("GroupMedia", "MosaicFork", "SwipeMediaViewer")

    /** The chat rows a grid was added to (weakly, so rows Discord drops can go), for [stop] to clean up. */
    private val gridRows = WeakHashMap<ConstraintLayout, Boolean>()

    override fun start(context: Context) {
        if (isOptionOn(gridOption)) patchGrid() else patchTaps()
        MediaViewer.isAttachedHere = true

        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBound", View::class.java),
            Hook { call ->
                try {
                    MediaViewer.attach(call.thisObject as WidgetMedia, call.args[0] as View, isOptionOn(closeOption))
                } catch (e: Throwable) {
                    logger.error("Couldn't add the media group to the viewer", e)
                }
            },
        )
    }

    private fun patchGrid() {
        // Only the first media row of a message stays; it draws the whole group.
        val companion = ChatListEntry.Companion::class.java
        patcher.patch(
            companion.declaredMethods.first { it.name == "createEmbedEntries" },
            Hook { call ->
                @Suppress("UNCHECKED_CAST")
                val entries = call.result as? List<ChatListEntry> ?: return@Hook
                try {
                    grouped(entries)?.let { call.result = it }
                } catch (e: Throwable) {
                    logger.error("Couldn't group a message's media", e)
                }
            },
        )

        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val row = call.thisObject as WidgetChatListAdapterItemAttachment
                try {
                    configureRow(row.itemView, call.args[1] as AttachmentEntry)
                } catch (e: Throwable) {
                    logger.error("Couldn't draw a media group", e)
                    // The row is reused for other messages: a grid left showing would cover their media.
                    row.itemView.findViewWithTag<View>(MediaGrid.TAG)?.visibility = View.GONE
                }
            },
        )
    }

    /** Without the grid: Discord's own media stay as they are, and tapping one opens it with the message's others. */
    private fun patchTaps() {
        val inlineId = Utils.getResId("chat_list_item_attachment_inline_media", "id")
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                val entry = call.args[1] as? AttachmentEntry ?: return@Hook
                // Discord sets its own listener again for each message, so a lone one needs nothing.
                if ((entry.message.attachments?.size ?: 0) < 2) return@Hook
                val inline = (call.thisObject as WidgetChatListAdapterItemAttachment).itemView.findViewById<View>(inlineId)
                // Shown as a file card.
                if (inline == null || inline.visibility != View.VISIBLE) return@Hook
                inline.setOnClickListener { view ->
                    val media = MediaGrid.mediaOf(entry.message)
                    val url = entry.attachment.f()
                    openGroup(view.context, entry, media, media.indexOfFirst { it.attachment.f() == url })
                }
            },
        )
    }

    /** Opens [media]'s item at [position], with the spoilers seen in the chat uncovered. */
    private fun openGroup(context: Context, entry: AttachmentEntry, media: List<MediaItem>, position: Int) {
        if (position < 0) return
        for (item in media) item.isRevealed = !MediaGrid.isHidden(item, entry.messageState)
        MediaViewer.open(context, entry.message.id, media, position)
    }

    /**
     * Takes the grids out of the chat rows they were added to. Discord reuses those rows for other messages, and with
     * the hooks gone nothing would hide them anymore: a grid would stay over every image later shown in its row.
     */
    override fun stop(context: Context) {
        MediaViewer.isAttachedHere = false
        val rows = synchronized(gridRows) { ArrayList(gridRows.keys).also { gridRows.clear() } }
        if (rows.isEmpty()) return
        Utils.mainThread.post {
            val lists = HashSet<RecyclerView>()
            for (row in rows) {
                val grid = row.findViewWithTag<View>(MediaGrid.TAG) ?: continue
                row.removeView(grid)
                (row.parent as? RecyclerView)?.let { lists.add(it) }
            }
            // Discord draws the rows again with its own media, which the grid had hidden.
            for (list in lists) list.adapter?.notifyDataSetChanged()
        }
    }

    private fun inlineMedia() = try {
        StoreStream.getUserSettings().isAttachmentMediaInline
    } catch (_: Throwable) {
        true
    }

    /** [entries] without the second and later media rows of a message with several, or null when nothing changes. */
    private fun grouped(entries: List<ChatListEntry>): List<ChatListEntry>? {
        if (!inlineMedia()) return null
        val first = entries.firstOrNull { it is AttachmentEntry } as? AttachmentEntry ?: return null
        val media = MediaGrid.mediaOf(first.message)
        if (media.size < 2) return null
        // MessageAttachment has no getter for its id (`d()` is its size, which two files can share), so the url tells
        // attachments apart.
        val urls = HashSet<String>()
        for (item in media) urls.add(item.attachment.f())
        val kept = media[0].attachment.f()
        return entries.filter { entry ->
            val url = (entry as? AttachmentEntry)?.attachment?.f() ?: return@filter true
            url !in urls || url == kept
        }
    }

    private fun configureRow(root: View, entry: AttachmentEntry) {
        val layout = root as? ConstraintLayout ?: return
        val inline = layout.findViewById<InlineMediaView>(Utils.getResId("chat_list_item_attachment_inline_media", "id")) ?: return
        var grid = layout.findViewWithTag<FrameLayout>(MediaGrid.TAG)
        val media = if (inlineMedia()) MediaGrid.mediaOf(entry.message) else emptyList()
        if (media.size < 2 || media[0].attachment.f() != entry.attachment.f()) {
            grid?.visibility = View.GONE
            return
        }

        // Discord drew the first item on its own: its media, file card and spoiler cover make way for the grid.
        inline.visibility = View.GONE
        inline.onPause()
        layout.findViewById<View>(Utils.getResId("chat_list_item_attachment_card", "id"))?.visibility = View.GONE
        layout.findViewById<View>(Utils.getResId("chat_list_item_attachment_spoiler", "id"))?.let { cover ->
            cover.animate().cancel()
            cover.visibility = View.GONE
        }

        if (grid == null) {
            grid = FrameLayout(layout.context).apply {
                tag = MediaGrid.TAG
                id = View.generateViewId()
            }
            // Placed where Discord's inline media goes, with its margins. The copy keeps the media's own layout widget
            // (ConstraintLayout's copy constructor shares it), so it gets a new one: shared, the hidden grid made the
            // media's widget hidden too, and a single image later shown in this reused row was laid out with no size.
            val params = ConstraintLayout.LayoutParams(inline.layoutParams as ConstraintLayout.LayoutParams)
            params.widget = ConstraintWidget()
            layout.addView(grid, params)
            synchronized(gridRows) { gridRows[layout] = true }
        }
        grid.visibility = View.VISIBLE
        val state = entry.messageState
        val width = EmbedResourceUtils.INSTANCE.computeMaximumImageWidthPx(layout.context) -
            ForwardLook.indent(layout.context, entry.message)
        val messageId = entry.message.id
        val height = MediaGrid.draw(
            grid,
            media,
            state,
            width,
            onTap = { position ->
                val item = media[position]
                if (MediaGrid.isHidden(item, state)) {
                    StoreStream.getMessageState().revealSpoilerEmbed(messageId, item.embedIndex)
                } else {
                    openGroup(layout.context, entry, media, position)
                }
            },
            // Holding the grid opens the message's menu, like holding Discord's own media.
            onHold = { layout.performLongClick() },
        )
        val params = grid.layoutParams as ConstraintLayout.LayoutParams
        if (params.width != width || params.height != height) {
            params.width = width
            params.height = height
            grid.layoutParams = params
        }
    }
}
