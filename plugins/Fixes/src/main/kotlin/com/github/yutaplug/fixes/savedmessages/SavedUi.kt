package com.github.yutaplug.fixes.savedmessages

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.aliucord.Utils
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.discord.utilities.color.ColorCompat
import com.discord.utilities.intent.IntentUtils

/** Bits of UI the bookmarks and reminders fixes share. */
internal object SavedUi {
    private const val OWN_PACKAGE = "com.github.yutaplug.fixes"

    /**
     * A row for the message long-press menu: a copy of its own Reply row, so it has the same padding, font and
     * icon spacing. Added after [afterId] (a row of that menu), or at the end.
     */
    fun addMenuRow(container: LinearLayout, id: Int, afterId: Int): TextView? {
        container.findViewById<TextView>(id)?.let { return it }
        val template = LayoutInflater.from(container.context)
            .inflate(Utils.getResId("widget_chat_list_actions", "layout"), null) as ViewGroup
        val row = template.findViewById<TextView>(Utils.getResId("dialog_chat_actions_reply", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = id
        val after = container.findViewById<View>(afterId)
        container.addView(row, if (after == null) container.childCount else container.indexOfChild(after) + 1)
        return row
    }

    /** One of Discord's drawables, by name. */
    fun discordDrawable(context: Context, name: String): Drawable? =
        Utils.getResId(name, "drawable").takeIf { it != 0 }?.let { ContextCompat.getDrawable(context, it) }

    /** One of Fixes' own drawables (shipped in the plugin), by name. */
    fun ownDrawable(name: String): Drawable? {
        val own = pluginResources ?: return null
        val id = own.getIdentifier(name, "drawable", OWN_PACKAGE)
        return if (id == 0) null else ResourcesCompat.getDrawable(own, id, null)
    }

    /** Set by the fixes from their plugin's resources. */
    @Volatile var pluginResources: android.content.res.Resources? = null

    /** [drawable], tinted like the icons in Discord's toolbars. */
    fun toolbarTint(context: Context, drawable: Drawable?, active: Boolean = false): Drawable? {
        drawable ?: return null
        val tinted = drawable.mutate()
        val attr = Utils.getResId(if (active) "colorInteractiveActive" else "colorInteractiveNormal", "attr")
        if (attr != 0) tinted.setTint(ColorCompat.getThemedColor(context, attr))
        return tinted
    }

    /** "Author: message", or whatever of it is known. */
    fun describe(item: SavedMessage): String = when {
        item.author != null && item.preview != null -> "${item.author}: ${item.preview}"
        item.preview != null -> item.preview
        item.author != null -> "Message from ${item.author}"
        else -> "A message you saved"
    }

    /** "#channel" or the DM's name, when the channel is known. */
    fun placeOf(item: SavedMessage): String? = try {
        StoreStream.getChannels().getChannel(item.channelId)?.let {
            ChannelUtils.d(it, Utils.appContext, true).toString().takeIf { name -> name.isNotEmpty() }
        }
    } catch (_: Throwable) {
        null
    }

    /** Opens the message in its channel. */
    fun jumpIntent(context: Context, item: SavedMessage): Intent =
        IntentUtils.RouteBuilders.selectChannel(item.channelId, item.guildId, item.messageId).setPackage(context.packageName)
}
