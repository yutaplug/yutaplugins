package com.github.yutaplug.fixes.voicechannelmenu

import android.content.Context
import android.content.ContextWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.api.channel.ChannelUtils
import com.discord.utilities.drawable.DrawableCompat
import com.discord.widgets.channels.list.WidgetChannelsListAdapter
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.channels.list.items.ChannelListItem
import com.discord.widgets.channels.list.items.ChannelListItemVoiceChannel
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.ThemeUi

/**
 * Long-pressing a voice channel in 126.21 only does something for members who can manage it, and then jumps straight
 * to its settings. Discord's channel sheet (what text channels open) already works for voice channels, its Edit Channel
 * included, so a long press opens that, for everyone. Newer Discord's voice channel menu has Copy Link, so the sheet
 * gets that row too, under Invite.
 */
internal class VoiceChannelSheet :
    Fix(
        "VoiceChannelMenu",
        "Voice channel menu",
        "Long-pressing a voice channel opens the channel menu like a text channel, with Copy Link, for everyone.",
    ) {
    /** Marks the Copy Link row this fix added to a sheet. */
    private val rowTag = Any()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsListAdapter.ItemChannelVoice::class.java.getDeclaredMethod(
                "onConfigure",
                Integer.TYPE,
                ChannelListItem::class.java,
            ),
            Hook { call ->
                val item = call.args[1] as? ChannelListItemVoiceChannel ?: return@Hook
                val channelId = item.channel.k()
                (call.thisObject as WidgetChannelsListAdapter.ItemChannelVoice).itemView.setOnLongClickListener { linkRow ->
                    val activity = activity(linkRow.context) ?: return@setOnLongClickListener false
                    WidgetChannelsListItemChannelActions.show(activity.supportFragmentManager, channelId)
                    true
                }
            },
        )
        patcher.patch(
            WidgetChannelsListItemChannelActions::class.java.getDeclaredMethod(
                "configureUI",
                WidgetChannelsListItemChannelActions.Model::class.java,
            ),
            Hook { call ->
                val channel = (call.args[0] as WidgetChannelsListItemChannelActions.Model).channel
                // Voice channels only: text channels' sheet already copies their link.
                if (!ChannelUtils.w(channel)) return@Hook
                val sheet = call.thisObject as WidgetChannelsListItemChannelActions
                val linkRow = copyLinkRow(sheet) ?: return@Hook
                val address = "https://discord.com/channels/${channel.i()}/${channel.k()}"
                linkRow.setOnClickListener {
                    Utils.setClipboard(address, address)
                    Utils.showToast(text(it.context, "copied_text", "Copied to clipboard"))
                    sheet.dismiss()
                }
            },
        )
    }

    /** Open sheets keep their Copy Link row until they close; new ones don't get it. */
    override fun stop(context: Context) {}

    /** The sheet's Copy Link row: a copy of its own Invite row, added right under it the first time. */
    private fun copyLinkRow(sheet: WidgetChannelsListItemChannelActions): TextView? {
        val inviteId = Utils.getResId("action_invite", "id")
        val invite = sheet.view?.findViewById<View>(inviteId) ?: return null
        val rows = invite.parent as? ViewGroup ?: return null
        rows.findViewWithTag<TextView>(rowTag)?.let { return it }
        val ctx = rows.context
        val layout = LayoutInflater.from(ctx).inflate(Utils.getResId("widget_channels_list_item_actions", "layout"), rows, false)
        val linkRow = layout.findViewById<TextView>(inviteId) ?: return null
        (linkRow.parent as ViewGroup).removeView(linkRow)
        linkRow.id = View.generateViewId()
        linkRow.tag = rowTag
        linkRow.visibility = View.VISIBLE
        linkRow.text = text(ctx, "copy_link", "Copy Link")
        val icon = Utils.getResId("ic_link_white_24dp", "drawable")
        if (icon != 0) {
            val tint = ThemeUi.color(ctx, "colorInteractiveNormal", linkRow.currentTextColor)
            linkRow.setCompoundDrawablesRelativeWithIntrinsicBounds(DrawableCompat.getDrawable(ctx, icon, tint), null, null, null)
        }
        rows.addView(linkRow, rows.indexOfChild(invite) + 1)
        return linkRow
    }

    private fun text(context: Context, name: String, fallback: String): String {
        val id = Utils.getResId(name, "string")
        return if (id == 0) fallback else context.getString(id)
    }

    private fun activity(context: Context): FragmentActivity? {
        var current = context
        while (current !is FragmentActivity) current = (current as? ContextWrapper)?.baseContext ?: return null
        return current
    }
}
