package com.github.yutaplug.fixes.builtincommands

import android.content.Context
import android.content.ContextWrapper
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.aliucord.Logger
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.DimenUtils
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.discord.utilities.time.TimeUtils
import com.lytefast.flexinput.R
import org.json.JSONArray
import org.json.JSONObject

/** The messages you scheduled, soonest first. Tapping one can send it now, change its time or cancel it. */
internal class ScheduledMessagesPage : SettingsPage() {
    private class Scheduled(val id: String, val channelId: Long, val text: String, val time: Long, val failed: Boolean)

    private val logger = Logger("Fixes/ScheduledMessages")

    // Aliucord's proxy never adds this page itself, so whether it's open is kept here.
    private var open = false
    private var busy = false

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Scheduled messages")
        open = true
        note("Loading…")
        load()
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    private fun load() {
        var found: List<Scheduled> = emptyList()
        CommandApi.background(logger, { found = read(CommandApi.request("GET", ROUTE)) }) { error ->
            if (!open) return@background
            linearLayout.removeAllViews()
            if (error != null) {
                note("Couldn't load your scheduled messages: $error")
            } else if (found.isEmpty()) {
                note("You have no scheduled messages. Type /schedule in a chat to make one.")
            } else {
                for (message in found) row(message)
                note("Tap a message to send it now, change its time or cancel it.")
            }
        }
    }

    private fun read(answer: String): List<Scheduled> {
        val list = JSONArray(answer)
        val messages = ArrayList<Scheduled>(list.length())
        var i = 0
        while (i < list.length()) {
            val entry = list.getJSONObject(i++)
            val message = entry.optJSONObject("create_args") ?: JSONObject()
            messages.add(
                Scheduled(
                    entry.getString("scheduled_message_id"),
                    message.optString("channel_id").toLongOrNull() ?: 0L,
                    message.optString("content"),
                    TimeUtils.parseUTCDate(entry.optString("send_at_timestamp")),
                    entry.optInt("state") != 0,
                ),
            )
        }
        messages.sortWith(Comparator { a, b -> a.time.compareTo(b.time) })
        return messages
    }

    private fun row(message: Scheduled) {
        val context = linearLayout.context
        val row = LinearLayout(context)
        row.orientation = LinearLayout.VERTICAL
        val touch = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, touch, true)) row.setBackgroundResource(touch.resourceId)
        row.setOnClickListener { choose(message) }
        row.addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
                text = if (message.text.isEmpty()) "Message without text" else message.text
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                background = null
                minHeight = 0
                minimumHeight = 0
                setPaddingRelative(paddingStart, DimenUtils.dpToPx(10), paddingEnd, 0)
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        val time = if (message.failed) "Couldn't be sent" else ScheduleTimes.describe(message.time)
        val place = StoreStream.getChannels().getChannel(message.channelId)?.let { ChannelUtils.d(it, context, true) }
        row.addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                text = if (place.isNullOrEmpty()) time else "$time · $place"
                background = null
                setPaddingRelative(paddingStart, DimenUtils.dpToPx(2), paddingEnd, DimenUtils.dpToPx(10))
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        linearLayout.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun choose(message: Scheduled) {
        val screen = activityOf(linearLayout.context) ?: return
        SelectDialog().apply {
            title = "Scheduled message"
            items = arrayOf("Send now", "Change the time", "Cancel message")
            onResultListener = { which ->
                when (which) {
                    0 -> change("Message sent") { CommandApi.request("POST", "$ROUTE/${message.id}/send", JSONObject()) }
                    1 -> ScheduleTimes.pick(screen, message.time.takeIf { it > System.currentTimeMillis() }) { time ->
                        change("Scheduled message updated") {
                            val body = JSONObject().put("scheduled_timestamp", ScheduleTimes.iso(time))
                            CommandApi.request("PATCH", "$ROUTE/${message.id}", body)
                        }
                    }
                    else -> change("Message canceled") { CommandApi.request("DELETE", "$ROUTE/${message.id}") }
                }
            }
        }.show(screen.supportFragmentManager, "FixesScheduled")
    }

    private fun change(done: String, request: () -> Unit) {
        if (busy) return
        busy = true
        CommandApi.background(logger, request) { error ->
            busy = false
            Utils.showToast(error ?: done)
            if (open) load()
        }
    }

    private fun note(value: String) {
        linearLayout.addView(
            TextView(linearLayout.context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                text = value
                background = null
                setPaddingRelative(paddingStart, DimenUtils.dpToPx(8), paddingEnd, DimenUtils.dpToPx(8))
            },
        )
    }

    private fun activityOf(context: Context): FragmentActivity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is FragmentActivity) return current
            current = current.baseContext
        }
        return null
    }

    private companion object {
        const val ROUTE = "/users/@me/scheduled-messages"
    }
}
