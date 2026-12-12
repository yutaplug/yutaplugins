package com.github.yutaplug.fixes.imagesearch

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.message.attachment.MessageAttachmentType
import com.discord.app.AppActivity
import com.discord.models.message.Message
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.discord.widgets.media.WidgetMedia
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixChoice
import com.github.yutaplug.fixes.channellist.ChannelListParts

/**
 * Reverse image search, in a sheet ([ImageSearchSheet]): TinEye's results right there, or another service's
 * ([SearchServices]) in the browser. Holding the fullscreen viewer's Open in Browser button searches the picture it
 * shows, and "Search Image" in the menu of a message with pictures (attachments, or embed and link preview images)
 * searches one of them.
 */
internal class ReverseImageSearchFix :
    Fix(
        "ReverseImageSearch",
        "Reverse image search",
        "Find where an image comes from: hold the Open in Browser button in the fullscreen viewer, or pick Search " +
            "Image in a message's menu. TinEye (where else it is on the web) and trace.moe (which anime scene it's " +
            "from) show their results right in the app: tap one to open its page, or hold it to copy the link. Google " +
            "Lens, Bing, Yandex, SauceNAO and IQDB open in your browser.",
    ) {
    private val searchWith = FixChoice(
        "imageSearchService",
        "Search with",
        "The service a search uses. With \"Ask each time\", the search lists them to pick one.",
        listOf("Ask each time" to SearchServices.ASK) + SearchServices.all.map { it.name to it.key },
        SearchServices.ASK,
    )

    override val fixChoices get() = listOf(searchWith)

    // The choice is read each time a search opens.
    override fun onChoiceChanged(choice: FixChoice) {}

    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        // Public, and sets up the viewer's menu again each time the screen is shown (after Discord's own items).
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

    /**
     * The viewer's Open in Browser item shows a button of the bar's own style instead (a menu item can't be held),
     * kept in the bar, since a row of the overflow menu can't be held either. A tap does what the item does; holding
     * it searches the picture.
     */
    private fun watchViewer(screen: WidgetMedia) {
        val toolbar = (screen.activity as? AppActivity)?.u ?: return
        val menu = toolbar.menu ?: return
        val item = menu.findItem(Utils.getResId("menu_media_browser", "id")) ?: return
        if (item.actionView is HoldableButton) return
        val button = HoldableButton(toolbar.context)
        // White, like the bar's other icons (the viewer's top bar is always dark): the menu draws the item's own icon
        // tinted, but the drawable itself is grey.
        button.setImageDrawable(
            item.icon?.constantState?.newDrawable()?.mutate()?.apply {
                setColorFilter(0xffffffff.toInt(), android.graphics.PorterDuff.Mode.SRC_IN)
            },
        )
        button.contentDescription = item.title
        // Discord's own handling of the item: open the link, or ask first when it doesn't trust it.
        button.setOnClickListener { menu.performIdentifierAction(item.itemId, 0) }
        button.setOnLongClickListener {
            // A viewer set up before the fix was turned off keeps the button: holding it does nothing then.
            if (!started) return@setOnLongClickListener false
            val url = screen.mostRecentIntent?.getStringExtra(INTENT_IMAGE_URL)?.trim()
            if (url == null || url.isEmpty()) return@setOnLongClickListener false
            button.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val host = screen.activity ?: return@setOnLongClickListener true
            ImageSearchSheet(listOf(SearchableImage(url, nameOf(url))), choiceOf(searchWith))
                .show(host.supportFragmentManager, "FixesImageSearch")
            true
        }
        item.actionView = button
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
    }

    /** A button in the bar's style, as its own class so a viewer that's shown again isn't set up twice. */
    private class HoldableButton(context: Context) :
        AppCompatImageButton(context, null, Utils.getResId("actionButtonStyle", "attr"))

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
            ImageSearchSheet(images, choiceOf(searchWith)).show(host.supportFragmentManager, "FixesImageSearch")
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
