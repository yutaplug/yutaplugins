package com.github.yutaplug.fixes.slowmodequeue

import android.content.Context
import android.content.ContextWrapper
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.aliucord.fragments.InputDialog
import com.aliucord.fragments.SelectDialog
import com.aliucord.fragments.SettingsPage
import com.aliucord.utils.DimenUtils
import com.discord.api.channel.ChannelUtils
import com.discord.stores.StoreStream
import com.lytefast.flexinput.R

/** Your messages that wait for a slowmode, in the order they're sent. Tapping one can edit, cancel or send it. */
internal class QueuedMessagesPage(private val queue: SlowmodeQueueFix) : SettingsPage() {
    // Aliucord's proxy never adds this page itself, so whether it's open is kept here.
    private var open = false

    override fun onViewBound(view: View) {
        super.onViewBound(view)
        setActionBarTitle("Queued messages")
        open = true
        queue.showOn(this)
        refresh()
    }

    override fun onDestroyView() {
        open = false
        queue.showOn(null)
        super.onDestroyView()
    }

    fun refresh() {
        if (!open) return
        linearLayout.removeAllViews()
        val messages = queue.mine()
        if (messages.isEmpty()) {
            note("No messages are waiting. Send one while a channel's slowmode counts down, and it's sent when that ends.")
            return
        }
        for (message in messages) row(message)
        note("Each message starts the slowmode again, so the next one in that channel waits for it. Tap a message to edit or cancel it.")
    }

    private fun row(message: WaitingMessage) {
        val context = linearLayout.context
        val row = LinearLayout(context)
        row.orientation = LinearLayout.VERTICAL
        val touch = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, touch, true)) row.setBackgroundResource(touch.resourceId)
        row.setOnClickListener { choose(message) }
        row.addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_Icon).apply {
                text = message.text
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                background = null
                minHeight = 0
                minimumHeight = 0
                setPaddingRelative(paddingStart, DimenUtils.dpToPx(10), paddingEnd, 0)
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        val place = StoreStream.getChannels().getChannel(message.channelId)?.let { ChannelUtils.d(it, context, true) }
        val details = ArrayList<String>()
        details.add(state(message))
        if (message.reply != null) details.add("Reply")
        if (!place.isNullOrEmpty()) details.add(place)
        row.addView(
            TextView(context, null, 0, R.i.UiKit_Settings_Item_SubText).apply {
                text = details.joinToString(" · ")
                background = null
                setPaddingRelative(paddingStart, DimenUtils.dpToPx(2), paddingEnd, DimenUtils.dpToPx(10))
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        linearLayout.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun state(message: WaitingMessage): String {
        if (queue.isHeld(message)) return "Not sent in time"
        val at = queue.sendsAt(message) ?: return "Waits for the one before it"
        val seconds = Math.max((at - queue.now() + 999) / 1000, 0L)
        return when {
            seconds == 0L -> "Sent now"
            seconds < 60 -> "Sent in less than a minute"
            seconds < 3600 -> "Sent in about ${(seconds + 59) / 60} min"
            else -> "Sent in about ${seconds / 3600} h ${seconds % 3600 / 60} min"
        }
    }

    private fun choose(message: WaitingMessage) {
        val screen = activityOf(linearLayout.context) ?: return
        val choices = ArrayList<Pair<String, () -> Unit>>()
        if (queue.isHeld(message)) choices.add("Send this channel's messages" to { queue.release(message) })
        choices.add("Edit" to { edit(message, screen) })
        choices.add("Cancel message" to { queue.cancel(message) })
        SelectDialog().apply {
            title = "Queued message"
            items = choices.map { it.first }.toTypedArray()
            onResultListener = { which -> choices[which].second() }
        }.show(screen.supportFragmentManager, "FixesQueued")
    }

    private fun edit(message: WaitingMessage, screen: FragmentActivity) {
        val dialog = InputDialog()
        dialog.setTitle("Edit message")
            .setPlaceholderText("Message")
            .setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            .setOnOkListener {
                val typed = dialog.input.trim()
                if (typed.isNotEmpty()) queue.edit(message, typed)
                dialog.dismiss()
            }
        dialog.setOnDialogShownListener {
            dialog.inputLayout.editText?.apply {
                setSingleLine(false)
                maxLines = 8
                setText(message.text)
                setSelection(text.length)
            }
            dialog.okButton.text = "Save"
        }
        dialog.show(screen.supportFragmentManager, "FixesQueuedEdit")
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
}
