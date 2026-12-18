package com.github.yutaplug.fixes.forward

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.stores.StoreNavigation
import com.discord.stores.StoreStream
import com.discord.utilities.channel.ChannelSelector
import com.discord.widgets.chat.list.actions.WidgetChatListActions
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import org.json.JSONObject

/**
 * Forwarding messages, from newer Discord: a Forward row in a message's menu opens [ForwardSheet], where you pick one
 * or more DMs and channels (favorites, starred there, come first) and can add a message.
 *
 * A forward is a message whose `message_reference` has type 1 (FORWARD) and points at the original; Discord makes the
 * copy (the snapshot) itself. An added message is sent after it, as newer Discord does. Only plain messages and
 * replies can be forwarded (Discord refuses the rest), so the row only shows for those.
 */
internal class ForwardFix :
    Fix(
        "ForwardMessages",
        "Forward messages",
        "Adds Forward to the message menu: send a message on to one or more DMs, channels and threads at once, with an " +
            "optional message. Star DMs and channels there to keep them at the top.",
    ) {
    private val rowId = View.generateViewId()

    /** Also a switch in the Forward sheet itself. */
    val goThereOption = FixOption(
        "forwardGoThere",
        "Go to the channel after forwarding",
        "Once the message is forwarded, opens the channel, thread or DM it went to (the first one picked, when " +
            "several were). Can also be switched in the Forward sheet.",
        false,
    )

    override val fixOptions get() = listOf(goThereOption)

    /** Read when a forward is sent. */
    override fun onOptionChanged(option: FixOption) {}

    private val navigation by lazy {
        (StoreStream::class.java.getField("Companion").get(null) as StoreStream.Companion).tabsNavigation
    }

    /** Opens [channelId] (a DM, channel or thread) in the chat, like tapping it in the channel list. */
    fun openChannel(context: Context, channelId: Long) {
        try {
            val selector = ChannelSelector.getInstance()
            if (StoreStream.getChannels().getChannel(channelId) == null) {
                selector.findAndSetThread(context, channelId)
            } else {
                selector.findAndSet(context, channelId)
            }
            navigation.selectHomeTab(StoreNavigation.PanelAction.CLOSE, true)
        } catch (e: Throwable) {
            logger.error("Couldn't open the channel the message was forwarded to", e)
        }
    }

    override fun start(context: Context) {
        patcher.patch(
            WidgetChatListActions::class.java.getDeclaredMethod("configureUI", WidgetChatListActions.Model::class.java),
            Hook { call ->
                try {
                    addRow(call.thisObject as WidgetChatListActions, call.args[0] as WidgetChatListActions.Model)
                } catch (e: Throwable) {
                    logger.error("Could not add Forward to the message menu", e)
                }
            },
        )
    }

    override fun stop(context: Context) {}

    private fun addRow(menu: WidgetChatListActions, model: WidgetChatListActions.Model) {
        val list = menu.view?.findViewById<LinearLayout>(Utils.getResId("dialog_chat_actions_container", "id")) ?: return
        val row = list.findViewById<TextView>(rowId) ?: makeRow(list) ?: return
        val message = model.message
        val channel = model.channel
        val type = message.type ?: 0
        val forwardable = channel != null && !message.isLocal && message.id > 0 && (type == 0 || type == REPLY_TYPE)
        row.visibility = if (forwardable) View.VISIBLE else View.GONE
        if (!forwardable) return
        row.setOnClickListener {
            // The menu's own screen: Aliucord's appActivity can be one that's already closed.
            val manager = menu.activity?.supportFragmentManager ?: return@setOnClickListener
            menu.dismiss()
            val preview = message.content?.replace('\n', ' ')?.trim() ?: ""
            ForwardSheet(this, Original(message.id, channel!!.k(), channel.i()), preview).show(manager, "FixesForward")
        }
    }

    /** A copy of the menu's Reply row (its look, padding and icon spacing), with the forward arrow, under Reply. */
    private fun makeRow(list: LinearLayout): TextView? {
        val context = list.context
        val menu = LayoutInflater.from(context).inflate(Utils.getResId("widget_chat_list_actions", "layout"), null) as ViewGroup
        val row = menu.findViewById<TextView>(Utils.getResId("dialog_chat_actions_reply", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = rowId
        row.text = "Forward"
        val reply = Utils.getResId("ic_reply_24dp", "drawable")
        // Newer Discord's forward arrow is its reply arrow turned the other way.
        val icon = if (reply != 0) ContextCompat.getDrawable(context, reply)?.let { Mirrored(it) } else null
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        val after = list.findViewById<View>(Utils.getResId("dialog_chat_actions_reply", "id"))
        list.addView(row, if (after == null) list.childCount else list.indexOfChild(after) + 1)
        return row
    }

    /** The message being forwarded. */
    class Original(val messageId: Long, val channelId: Long, val guildId: Long)

    /** Forwards [original] to [channelId], then sends [note] there if there is one. Blocking. */
    fun send(original: Original, channelId: Long, note: String) {
        val reference = JSONObject()
            .put("type", 1)
            .put("message_id", original.messageId.toString())
            .put("channel_id", original.channelId.toString())
        if (original.guildId != 0L) reference.put("guild_id", original.guildId.toString())
        post(channelId, JSONObject().put("message_reference", reference))
        if (note.isNotEmpty()) post(channelId, JSONObject().put("content", note))
    }

    private fun post(channelId: Long, body: JSONObject) {
        Http.Request.newDiscordRNRequest("/channels/$channelId/messages", "POST").use { request ->
            request.setHeader("Content-Type", "application/json")
            val response = request.executeWithBody(body.toString())
            if (!response.ok()) throw IllegalStateException("HTTP ${response.statusCode}: ${response.text()}")
        }
    }

    /** [inner] drawn mirrored left to right: newer Discord's forward arrow, from the reply arrow. */
    internal class Mirrored(private val inner: Drawable) : Drawable() {
        override fun draw(canvas: Canvas) {
            inner.bounds = bounds
            canvas.save()
            canvas.scale(-1f, 1f, bounds.exactCenterX(), bounds.exactCenterY())
            inner.draw(canvas)
            canvas.restore()
        }

        override fun getIntrinsicWidth() = inner.intrinsicWidth

        override fun getIntrinsicHeight() = inner.intrinsicHeight

        override fun setAlpha(alpha: Int) {
            inner.alpha = alpha
        }

        override fun setColorFilter(filter: ColorFilter?) {
            inner.colorFilter = filter
        }

        @Suppress("DEPRECATION")
        override fun getOpacity() = inner.opacity

        override fun setTint(tint: Int) = inner.setTint(tint)

        override fun setTintList(tint: android.content.res.ColorStateList?) = inner.setTintList(tint)
    }

    private companion object {
        const val REPLY_TYPE = 19
    }
}
