package com.github.yutaplug.fixes.imagesearch

import android.content.Context
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.message.attachment.MessageAttachmentType
import com.discord.models.message.Message
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.media.WidgetMedia
import com.facebook.samples.zoomable.ZoomableDraweeView
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * Reverse image search with TinEye, in a sheet ([ImageSearchSheet]) instead of a browser. Holding the picture in the
 * fullscreen viewer searches it, and "Search Image" in the menu of a message with pictures (attachments, or embed
 * and link preview images) searches one of them.
 *
 * The viewer's zoomable image turns long presses off (`setIsLongpressEnabled(false)` in `configureMediaImage`) and
 * hands its gestures to a tap listener through its wrapper (`ZoomableDraweeView.t`, whose `j` gets every gesture,
 * long presses included). After the screen sets that up, long presses are turned back on and its listener is wrapped
 * so a long press opens the search.
 */
internal class ReverseImageSearchFix :
    Fix(
        "ReverseImageSearch",
        "Reverse image search",
        "Find where an image comes from with TinEye, right in the app: hold a picture in the fullscreen viewer, or " +
            "pick Search Image in a message's menu. Tap a result to open its page, or hold it to copy the link.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        // Public, and runs after configureMediaImage each time the screen is shown.
        patcher.patch(
            WidgetMedia::class.java.getDeclaredMethod("onViewBoundOrOnResume"),
            Hook { call ->
                try {
                    watchViewer(call.thisObject as WidgetMedia)
                } catch (e: Throwable) {
                    logger.error("Couldn't add image search to the viewer", e)
                }
            },
        )
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                try {
                    addRow(call.thisObject as WidgetChatListActions, call.args[0] as WidgetChatListActions.Model)
                } catch (e: Throwable) {
                    logger.error("Couldn't add Search Image to the message menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    // region viewer

    private fun watchViewer(screen: WidgetMedia) {
        val root = screen.view ?: return
        val image = root.findViewById<View>(Utils.getResId("media_image", "id")) as? ZoomableDraweeView ?: return
        val wrapper = image.t ?: return
        val current = wrapper.j
        if (current is HoldToSearch) return
        image.setIsLongpressEnabled(true)
        wrapper.j = HoldToSearch(current ?: GestureDetector.SimpleOnGestureListener()) {
            // A viewer opened before the fix was turned off keeps the wrapper: it does nothing then.
            if (!started) return@HoldToSearch
            val url = screen.mostRecentIntent?.getStringExtra(INTENT_IMAGE_URL)?.trim() ?: return@HoldToSearch
            if (url.isEmpty()) return@HoldToSearch
            image.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val host = screen.activity ?: return@HoldToSearch
            ImageSearchSheet(listOf(SearchableImage(url, nameOf(url)))).show(host.supportFragmentManager, "FixesImageSearch")
        }
    }

    /** Discord's tap listener for the viewer, with long presses opening the search. Everything else goes to it. */
    private class HoldToSearch(
        private val inner: GestureDetector.SimpleOnGestureListener,
        private val onHold: () -> Unit,
    ) : GestureDetector.SimpleOnGestureListener() {
        override fun onLongPress(e: MotionEvent) {
            inner.onLongPress(e)
            onHold()
        }

        override fun onDoubleTap(e: MotionEvent) = inner.onDoubleTap(e)

        override fun onDoubleTapEvent(e: MotionEvent) = inner.onDoubleTapEvent(e)

        override fun onDown(e: MotionEvent) = inner.onDown(e)

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float) =
            inner.onFling(e1, e2, velocityX, velocityY)

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float) =
            inner.onScroll(e1, e2, distanceX, distanceY)

        override fun onShowPress(e: MotionEvent) = inner.onShowPress(e)

        override fun onSingleTapConfirmed(e: MotionEvent) = inner.onSingleTapConfirmed(e)

        override fun onSingleTapUp(e: MotionEvent) = inner.onSingleTapUp(e)
    }

    // endregion

    // region message menu

    private fun addRow(menu: WidgetChatListActions, model: WidgetChatListActions.Model) {
        val list = menu.view?.findViewById<LinearLayout>(Utils.getResId("dialog_chat_actions_container", "id")) ?: return
        val row = list.findViewById<TextView>(rowId) ?: makeRow(list) ?: return
        val images = imagesOf(model.message)
        row.visibility = if (images.isEmpty()) View.GONE else View.VISIBLE
        if (images.isEmpty()) return
        row.setOnClickListener { v ->
            // The menu's own screen: Aliucord's appActivity can be one that's already closed.
            val host = menu.activity ?: ChannelListParts.activityOf(v.context) as? FragmentActivity ?: return@setOnClickListener
            menu.dismiss()
            ImageSearchSheet(images).show(host.supportFragmentManager, "FixesImageSearch")
        }
    }

    /** A copy of the menu's Reply row (its look, padding and icon tint), with a magnifier, at the end of the menu. */
    private fun makeRow(list: LinearLayout): TextView? {
        val context = list.context
        val template = LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_actions", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(Utils.getResId("dialog_chat_actions_reply", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = rowId
        row.text = "Search Image"
        val icon = Utils.getResId("ic_search_white_24dp", "drawable")
        // The row's layout tints its icon (colorInteractiveNormal), and AppCompat reapplies that to a new drawable.
        if (icon != 0) row.setCompoundDrawablesRelativeWithIntrinsicBounds(ContextCompat.getDrawable(context, icon), null, null, null)
        list.addView(row)
        return row
    }

    /** The message's pictures: image attachments, then embed images (or their thumbnails), without repeats. */
    private fun imagesOf(message: Message): List<SearchableImage> {
        val found = LinkedHashMap<String, SearchableImage>()
        for (attachment in message.attachments.orEmpty()) {
            if (attachment.e() != MessageAttachmentType.IMAGE) continue
            val url = attachment.f() ?: continue
            val proxy = attachment.c()?.takeIf { it.isNotEmpty() }
            val preview = if (proxy != null) "$proxy?width=$PREVIEW&height=$PREVIEW" else url
            found[url] = SearchableImage(url, attachment.a() ?: nameOf(url), preview)
        }
        for (embed in message.embeds.orEmpty()) {
            val url = embed.f()?.c() ?: embed.h()?.c() ?: continue
            if (url.isEmpty() || found.containsKey(url)) continue
            val preview = embed.f()?.b() ?: embed.h()?.b() ?: url
            val title = embed.j()?.trim()?.takeIf { it.isNotEmpty() } ?: nameOf(url)
            found[url] = SearchableImage(url, title, preview)
        }
        return found.values.toList()
    }

    // endregion

    private fun nameOf(url: String): String =
        url.substringBefore('?').substringAfterLast('/').takeIf { it.isNotEmpty() } ?: "Image"

    private companion object {
        /** WidgetMedia's extra with the shown picture's address. */
        const val INTENT_IMAGE_URL = "INTENT_IMAGE_URL"
        const val PREVIEW = 160
    }
}
