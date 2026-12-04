package com.github.yutaplug.fixes.plugininstall

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.constraintlayout.solver.widgets.ConstraintWidget
import androidx.constraintlayout.widget.ConstraintLayout
import com.aliucord.Utils
import com.aliucord.fragments.ConfirmDialog
import com.aliucord.patcher.Hook
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemAttachment
import com.discord.widgets.chat.list.adapter.WidgetChatListAdapterItemMessage
import com.discord.widgets.chat.list.entries.AttachmentEntry
import com.discord.widgets.chat.list.entries.ChatListEntry
import com.discord.widgets.chat.list.entries.MessageEntry
import com.github.yutaplug.fixes.AttachmentCardSlots
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.pluginbrowser.RepoInstaller
import java.util.WeakHashMap

/**
 * Aliucord installs plugins only through the message menu (hold the message, then Install). This puts the button in
 * the chat: under a plugin zip's file card, and as a plugin card under a message that links one on GitHub. Only where
 * Aliucord's menu would offer it, unless "Install plugins from anywhere" is on ([InstallSources]).
 */
internal class PluginInstallFix :
    Fix(
        "PluginInstallButtons",
        "Plugin install buttons",
        "Plugin zips and links to them get an Install button in the chat (under the file, or on a card under the " +
            "message), so you don't have to hold the message and use its menu. Like Aliucord's menu, only in the " +
            "Aliucord server's plugin channels unless \"Install plugins from anywhere\" is on.",
    ) {
    /** The plugins being downloaded, by name. */
    private val busy = HashSet<String>()

    /** Every button row shown, with the plugin it's for, to update them when an install ends. */
    private val rows = WeakHashMap<ViewGroup, Shown>()

    /**
     * What a button row shows. Never a view: the map holds its values strongly, and a value reaching its own row (a
     * card holds its row) kept every card ever drawn, with its screen, in memory. A link card is the row's parent.
     */
    private class Shown(val offer: PluginOffer, val trusted: Boolean, val onCard: Boolean)

    private fun cardOf(row: ViewGroup, shown: Shown): ViewGroup? = if (shown.onCard) row.parent as? ViewGroup else null

    /** The links each card column was made for. */
    private val shownLinks = WeakHashMap<View, String>()

    private val textId by lazy { Utils.getResId("chat_list_adapter_item_text", "id") }
    private val fileCardId by lazy { Utils.getResId("chat_list_item_attachment_card", "id") }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListAdapterItemMessage::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                try {
                    val item = call.thisObject as WidgetChatListAdapterItemMessage
                    showLinks(item.itemView, call.args[1] as? MessageEntry)
                } catch (e: Throwable) {
                    logger.error("Couldn't show a message's plugin links", e)
                }
            },
        )
        patcher.patch(
            WidgetChatListAdapterItemAttachment::class.java.getDeclaredMethod("onConfigure", Integer.TYPE, ChatListEntry::class.java),
            Hook { call ->
                try {
                    val item = call.thisObject as WidgetChatListAdapterItemAttachment
                    showFileButton(item.itemView, call.args[1] as? AttachmentEntry)
                } catch (e: Throwable) {
                    logger.error("Couldn't show a plugin file's install button", e)
                }
            },
        )
    }

    override fun stop(context: Context) {
        for (row in ArrayList(rows.keys)) {
            val shown = rows[row] ?: continue
            val card = cardOf(row, shown)
            (card?.parent as? View ?: row).visibility = View.GONE
        }
        rows.clear()
    }

    // ---- Links ----

    private fun showLinks(itemView: View, entry: MessageEntry?) {
        val root = itemView as? ConstraintLayout ?: return
        val text = root.findViewById<View>(textId) ?: return
        val message = entry?.message
        val offers = if (message != null && text.visibility == View.VISIBLE) PluginOffers.inText(message.content) else emptyList()
        val allowed = offers.isNotEmpty() && InstallSources.allows(message!!, entry.author)
        val column = root.findViewWithTag<LinearLayout>(COLUMN_TAG)
        if (!allowed) {
            column?.visibility = View.GONE
            return
        }
        val cards = column ?: addColumn(root, text)
        val trusted = InstallSources.isTrusted(message!!, entry.author)
        // Cards are kept while the row shows the same links, and made again for other ones.
        val key = offers.joinToString("\n") { it.download }
        if (shownLinks[cards] != key) {
            cards.removeAllViews()
            for (offer in offers) {
                val card = InstallViews.linkCard(cards)
                val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                params.topMargin = ThemeUi.dp(cards.context, 4)
                params.bottomMargin = ThemeUi.dp(cards.context, 4)
                cards.addView(card, params)
            }
            shownLinks[cards] = key
        }
        var i = 0
        while (i < offers.size && i < cards.childCount) {
            val card = cards.getChildAt(i) as ViewGroup
            val row = card.findViewById<ViewGroup>(Utils.getResId("buttonsContainer", "id"))
            rows[row] = Shown(offers[i], trusted, true)
            bind(row)
            i++
        }
        cards.visibility = View.VISIBLE
    }

    /**
     * A column for the cards right under the message's text, as wide as the text. What Discord shows under the text
     * (the sending/failed line, the typing dots) is moved under the column; while the column is hidden, it takes no
     * room and they sit under the text as before.
     *
     * Its place is a copy of the text's own: ConstraintLayout lays children out from their *resolved* start and end
     * anchors, which params made in code only get on a later pass, so a column given just `startToStart` and the like
     * was laid out unanchored, on top of the message at the row's top left. The copy brings the text's resolved
     * anchors (the same width in both of Discord's message layouts) and gets its own layout widget, since the copy
     * constructor shares the text's.
     */
    private fun addColumn(root: ConstraintLayout, text: View): LinearLayout {
        val column = LinearLayout(root.context)
        column.orientation = LinearLayout.VERTICAL
        column.id = View.generateViewId()
        column.tag = COLUMN_TAG
        val params = ConstraintLayout.LayoutParams(text.layoutParams as ConstraintLayout.LayoutParams)
        params.widget = ConstraintWidget()
        params.height = ViewGroup.LayoutParams.WRAP_CONTENT
        params.constrainedHeight = false
        params.topToTop = ConstraintLayout.LayoutParams.UNSET
        params.bottomToTop = ConstraintLayout.LayoutParams.UNSET
        params.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
        params.baselineToBaseline = ConstraintLayout.LayoutParams.UNSET
        params.topToBottom = text.id
        params.topMargin = 0
        params.bottomMargin = 0
        root.addView(column, params)
        // Grouped messages pin their text to the row's top and bottom, which would center it above the cards.
        val textParams = text.layoutParams as ConstraintLayout.LayoutParams
        if (textParams.bottomToBottom == ConstraintLayout.LayoutParams.PARENT_ID) {
            textParams.bottomToBottom = ConstraintLayout.LayoutParams.UNSET
            text.layoutParams = textParams
        }
        for (name in arrayOf("chat_list_adapter_item_text_loading", "chat_overlay_typing_dots")) {
            val below = root.findViewById<View>(Utils.getResId(name, "id")) ?: continue
            val belowParams = below.layoutParams as? ConstraintLayout.LayoutParams ?: continue
            if (belowParams.topToBottom == text.id) {
                belowParams.topToBottom = column.id
                below.layoutParams = belowParams
            }
        }
        return column
    }

    // ---- Attachments ----

    private fun showFileButton(itemView: View, entry: AttachmentEntry?) {
        val card = itemView.findViewById<ViewGroup>(fileCardId) ?: return
        val offer = if (entry != null && card.visibility == View.VISIBLE) PluginOffers.ofAttachment(entry.attachment) else null
        val existing = card.findViewWithTag<ViewGroup>(FILE_ROW_TAG)
        if (offer == null || !InstallSources.allows(entry!!.message, null)) {
            existing?.visibility = View.GONE
            return
        }
        val row = AttachmentCardSlots.slot(card, FILE_ROW_TAG) {
            InstallViews.buttonRow(card.context).also {
                val pad = ThemeUi.dp(card.context, 8)
                it.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(pad, 0, pad, 0) }
            }
        } as? ViewGroup ?: return
        row.visibility = View.VISIBLE
        rows[row] = Shown(offer, InstallSources.isTrusted(entry.message, null), false)
        bind(row)
    }

    // ---- Installing ----

    private fun bind(row: ViewGroup) {
        val shown = rows[row] ?: return
        val offer = shown.offer
        val installed = RepoInstaller.isInstalled(offer.name)
        val working = busy.contains(offer.name)
        val onClick: (View) -> Unit = { button -> askToInstall(button, shown) }
        val card = cardOf(row, shown)
        if (card != null) {
            InstallViews.bindCard(card, offer, RepoInstaller.installedVersion(offer.name), installed, working, onClick)
        } else {
            InstallViews.bindRow(row, offer, installed, working, onClick)
        }
    }

    /** Plugins from outside Aliucord's trusted channels run code nobody there has checked, so those are confirmed. */
    private fun askToInstall(button: View, shown: Shown) {
        if (shown.trusted) {
            install(shown.offer)
            return
        }
        val screen = ChannelListParts.activityOf(button.context)
            ?: OpenActivities.front() as? androidx.fragment.app.FragmentActivity
            ?: return
        val dialog = ConfirmDialog()
        dialog.setTitle("Install ${shown.offer.name}?")
            .setDescription(
                "This plugin wasn't posted in the Aliucord server's plugin channels, so nobody there has checked it. " +
                    "A plugin can do anything with your Discord account: only install it if you trust who made it.",
            )
            .setIsDangerous(true)
            .setOnOkListener {
                dialog.dismiss()
                install(shown.offer)
            }
        dialog.show(screen.supportFragmentManager, "FixesPluginInstall")
    }

    private fun install(offer: PluginOffer) {
        if (!busy.add(offer.name)) return
        refresh(offer.name)
        RepoInstaller.installZip(offer.name, offer.download) {
            busy.remove(offer.name)
            refresh(offer.name)
        }
    }

    /** Redraws every button for [name], which may be under several messages. */
    private fun refresh(name: String) {
        for (row in ArrayList(rows.keys)) {
            if (rows[row]?.offer?.name == name) bind(row)
        }
    }

    private companion object {
        const val COLUMN_TAG = "fixes.pluginLinkCards"
        const val FILE_ROW_TAG = "fixes.pluginFileInstall"
    }
}
