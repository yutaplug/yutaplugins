package com.github.yutaplug.fixes.plugininstall

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.facebook.drawee.view.SimpleDraweeView

/**
 * The views install buttons are made of, all taken from Discord's gift card (`widget_chat_list_adapter_item_gift`),
 * the chat card with a big action button: its button row for file attachments, and the whole card for links.
 */
internal object InstallViews {
    private fun id(name: String) = Utils.getResId(name, "id")

    private fun giftCard(context: Context, parent: ViewGroup?): ViewGroup =
        LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_adapter_item_gift", "layout"), parent, false)
            as ViewGroup

    /** The gift card's button row on its own: Install (green), Reinstall (blue), and nothing else. */
    fun buttonRow(context: Context): ViewGroup {
        val card = giftCard(context, null)
        val row = card.findViewById<ViewGroup>(id("buttonsContainer"))
        card.removeView(row)
        prepareRow(row)
        return row
    }

    private fun prepareRow(row: ViewGroup) {
        var i = 0
        while (i < row.childCount) row.getChildAt(i++).visibility = View.GONE
    }

    /** Shows [offer]'s button in [row]: Install, Reinstall, or a greyed out Installing… while it downloads. */
    fun bindRow(row: ViewGroup, offer: PluginOffer, installed: Boolean, busy: Boolean, onClick: (View) -> Unit) {
        val install = row.findViewById<TextView>(id("item_gift_accept_button"))
        val reinstall = row.findViewById<TextView>(id("item_gift_open_button"))
        val shown = if (installed) reinstall else install
        val hidden = if (installed) install else reinstall
        hidden.visibility = View.GONE
        hidden.setOnClickListener(null)
        shown.visibility = View.VISIBLE
        shown.tag = offer.download
        shown.isEnabled = !busy
        shown.text = when {
            busy -> "Installing…"
            installed -> "Reinstall ${offer.name}"
            else -> "Install ${offer.name}"
        }
        shown.setOnClickListener { onClick(it) }
    }

    /** A card for a linked plugin: the gift card with the plugin's name, where it's from, and its button row. */
    fun linkCard(parent: ViewGroup): ViewGroup {
        val card = giftCard(parent.context, parent)
        // The gift's faded art and its gradient sit in the first child, which has no id.
        card.getChildAt(0)?.visibility = View.GONE
        card.findViewById<TextView>(id("item_gift_header")).text = "Aliucord plugin"
        val archive = Utils.getResId("ic_file_archive", "drawable")
        if (archive != 0) card.findViewById<SimpleDraweeView>(id("item_gift_image")).setActualImageResource(archive)
        prepareRow(card.findViewById(id("buttonsContainer")))
        return card
    }

    fun bindCard(card: ViewGroup, offer: PluginOffer, installedVersion: String?, installed: Boolean, busy: Boolean, onClick: (View) -> Unit) {
        card.findViewById<TextView>(id("item_gift_name")).text = offer.name
        val from = card.findViewById<TextView>(id("item_gift_expires"))
        from.text = offer.source?.let { "From $it on GitHub" } ?: ""
        from.visibility = if (offer.source != null) View.VISIBLE else View.GONE
        val state = card.findViewById<TextView>(id("item_gift_subtext"))
        state.text = when {
            installedVersion != null -> "Version $installedVersion is installed"
            installed -> "Installed"
            else -> "Not installed"
        }
        bindRow(card.findViewById(id("buttonsContainer")), offer, installed, busy, onClick)
    }
}
