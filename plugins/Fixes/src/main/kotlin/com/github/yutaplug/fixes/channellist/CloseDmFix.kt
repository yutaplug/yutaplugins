package com.github.yutaplug.fixes.channellist

import android.content.Context
import android.view.View
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.aliucord.utils.RxUtils.await
import com.discord.utilities.rest.RestAPI
import com.discord.widgets.channels.list.WidgetChannelsListItemChannelActions
import com.discord.widgets.notice.WidgetNoticeDialog
import com.github.yutaplug.fixes.Fix

/**
 * "Close DM" in the sheet that opens when you hold a DM in the DM list, like newer Discord: it hides the DM until
 * a new message arrives (Discord's close channel request, the same as the official apps). A group DM gets "Leave
 * Group" instead, after asking, since closing one leaves it.
 */
internal class CloseDmFix :
    Fix(
        "CloseDMs",
        "Close DMs",
        "Adds Close DM (and Leave Group for group DMs) to the sheet that opens when you hold a DM in the DM list.",
    ) {
    private val rowId = View.generateViewId()

    override fun start(context: Context) {
        patcher.patch(
            WidgetChannelsListItemChannelActions::class.java.getDeclaredMethod("configureUI", WidgetChannelsListItemChannelActions.Model::class.java),
            Hook { call ->
                val sheet = call.thisObject as WidgetChannelsListItemChannelActions
                val channel = (call.args[0] as WidgetChannelsListItemChannelActions.Model).channel
                val type = channel.D()
                val row = ChannelListParts.sheetRow(sheet, rowId, Utils.getResId("text_action_mute", "id")) ?: return@Hook
                if (type != DM && type != GROUP_DM) {
                    row.visibility = View.GONE
                    return@Hook
                }
                row.visibility = View.VISIBLE
                ChannelListParts.label(row, if (type == DM) "Close DM" else "Leave Group", "ic_close_24dp", danger = true)
                row.setOnClickListener {
                    val activity = sheet.activity ?: return@setOnClickListener
                    sheet.dismiss()
                    if (type == DM) {
                        close(channel.k(), "Couldn't close the DM")
                    } else {
                        // Discord's own leave dialog (its Leave Group button), so Leave groups silently finds it too.
                        val leave = activity.getString(Utils.getResId("leave_group_dm", "string"))
                        WidgetNoticeDialog.Builder(activity)
                            .setTitle(leave)
                            .setMessage("You won't be able to rejoin this group unless you're added again.")
                            .setDialogAttrTheme(Utils.getResId("notice_theme_positive_red", "attr"))
                            .setPositiveButton(leave) { close(channel.k(), "Couldn't leave the group") }
                            .setNegativeButton(activity.getString(Utils.getResId("cancel", "string"))) {}
                            .show(activity.supportFragmentManager)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {}

    /** Discord's close (and, for groups, leave) request; the DM list updates from the gateway. */
    private fun close(channelId: Long, failure: String) {
        // Made here, on the main thread during the dialog's click, like Discord's own leave: Leave groups silently
        // swaps in its request only then. It's sent when awaited.
        val request = RestAPI.getApi().deleteChannel(channelId)
        Utils.threadPool.execute {
            val (_, error) = request.await()
            if (error != null) {
                logger.error(failure, error)
                Utils.mainThread.post { Utils.showToast("$failure: ${error.message ?: "unknown error"}") }
            }
        }
    }

    private companion object {
        const val DM = 1
        const val GROUP_DM = 3
    }
}
