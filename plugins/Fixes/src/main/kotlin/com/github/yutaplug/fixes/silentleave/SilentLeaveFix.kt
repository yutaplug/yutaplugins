package com.github.yutaplug.fixes.silentleave

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.aliucord.Http
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.patcher.PreHook
import com.discord.api.channel.Channel
import com.discord.stores.StoreStream
import com.discord.utilities.rest.RestAPI
import com.discord.views.CheckedSetting
import com.discord.widgets.notice.WidgetNoticeDialog
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.FixOption
import rx.Observable
import java.util.concurrent.Callable

/**
 * Leave a group DM without the "left the group" message, like newer Discord: every Leave Group dialog (the chat's ⋮
 * menu, the group's settings, and Close DMs' Leave Group) gets a "Leave without notifying other members" checkbox.
 * With it checked, the leave request goes out as `DELETE /channels/{id}?silent=true`.
 *
 * The dialogs are Discord's `WidgetNoticeDialog`, recognized by their Leave Group button. Their OK action is wrapped
 * so the checkbox's state is only in effect while it runs: Discord builds the leave request (`RestAPI.deleteChannel`)
 * right there, and the hook on that swaps in the silent request.
 */
internal class SilentLeaveFix :
    Fix(
        "SilentLeave",
        "Leave groups silently",
        "Adds \"Leave without notifying other members\" to the Leave Group dialog, so the group isn't told you left.",
    ) {
    private val checkedOption = FixOption(
        "silentLeaveChecked",
        "Checked by default",
        "The checkbox starts checked, so leaving is silent unless you uncheck it.",
        false,
    )

    override val fixOptions get() = listOf(checkedOption)

    private val boxId = View.generateViewId()

    /** Set only while a Leave Group dialog's confirm action runs, with its checkbox checked (main thread). */
    private var leavingSilently = false

    override fun start(context: Context) {
        val listenerField = WidgetNoticeDialog::class.java.getDeclaredField("listenerMap").apply { isAccessible = true }
        val bound = WidgetNoticeDialog::class.java.getDeclaredMethod("onViewBound", View::class.java)

        // Before Discord hands the buttons their actions: wrap Leave Group's confirm.
        patcher.patch(
            bound,
            PreHook { call ->
                val dialog = call.thisObject as WidgetNoticeDialog
                if (!isLeaveDialog(dialog)) return@PreHook
                val actions = listenerField.get(dialog) as? Map<*, *> ?: return@PreHook
                val okId = Utils.getResId("OK_BUTTON", "id")
                val confirm = actions[okId] ?: return@PreHook
                val wrapped = HashMap<Any?, Any?>(actions)
                wrapped[okId] = { view: View ->
                    val box = view.findViewById<CheckedSetting>(boxId)
                    leavingSilently = box?.isChecked == true
                    try {
                        // Discord's own Function1; called by reflection, a Kotlin cast to a function type fails.
                        confirm.javaClass.getMethod("invoke", Any::class.java).invoke(confirm, view)
                    } finally {
                        leavingSilently = false
                    }
                }
                listenerField.set(dialog, wrapped)
            },
        )

        // After: the checkbox under the dialog's text.
        patcher.patch(
            bound,
            Hook { call ->
                val dialog = call.thisObject as WidgetNoticeDialog
                if (!isLeaveDialog(dialog)) return@Hook
                val root = call.args[0] as View
                if (root.findViewById<View>(boxId) != null) return@Hook
                val body = root.findViewById<ViewGroup>(Utils.getResId("notice_body_container", "id")) ?: return@Hook
                val box = Utils.createCheckedSetting(
                    root.context,
                    CheckedSetting.ViewType.CHECK,
                    "Leave without notifying other members",
                    null,
                )
                box.id = boxId
                box.isChecked = isOptionOn(checkedOption)
                body.addView(box)
            },
        )

        patcher.patch(
            RestAPI::class.java.getDeclaredMethod("deleteChannel", java.lang.Long.TYPE),
            PreHook { call ->
                if (!leavingSilently) return@PreHook
                val channelId = call.args[0] as Long
                val channel: Channel = StoreStream.getChannels().getChannel(channelId) ?: return@PreHook
                if (channel.D() != GROUP_DM) return@PreHook
                call.result = Observable.D(Callable { leaveSilently(channelId, channel) })
            },
        )
    }

    override fun stop(context: Context) {
        leavingSilently = false
    }

    /** Leave Group's dialogs are the notice dialogs whose confirm button says Leave Group. */
    private fun isLeaveDialog(dialog: WidgetNoticeDialog): Boolean {
        val ok = dialog.arguments?.getCharSequence("ok_text")?.toString() ?: return false
        val context = dialog.context ?: return false
        val label = Utils.getResId("leave_group_dm", "string").takeIf { it != 0 } ?: return false
        return ok == context.getString(label)
    }

    /**
     * The leave request, run when Discord subscribes (on its network thread). Discord's callers only want the
     * channel back, so the stored one is returned rather than parsing the response.
     */
    private fun leaveSilently(channelId: Long, channel: Channel): Channel {
        Http.Request.newDiscordRNRequest("/channels/$channelId?silent=true", "DELETE").use { request ->
            request.execute().use { response ->
                if (!response.ok()) {
                    logger.warn("Silent leave failed: HTTP ${response.statusCode}")
                    throw IllegalStateException("Couldn't leave the group (HTTP ${response.statusCode})")
                }
            }
        }
        return channel
    }

    private companion object {
        const val GROUP_DM = 3
    }
}
