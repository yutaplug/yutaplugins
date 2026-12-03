package com.github.yutaplug.fixes.markallread

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aliucord.Utils
import com.aliucord.widgets.BottomSheet
import com.lytefast.flexinput.R

/**
 * The sheet opened by holding the Direct Messages button: "Mark All DMs as Read" and "Mark All Servers as Read",
 * copies of the channel sheet's own Mark As Read row, each with how many are unread once that's known.
 */
internal class MarkAllReadSheet(private val owner: MarkAllReadFix? = null) : BottomSheet() {
    @Volatile private var open = false

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        val fix = owner
        if (fix == null) {
            // Android brought the sheet back without its fix (after the app was closed in the background).
            dismiss()
            return
        }
        open = true
        val context = requireContext()
        addView(TextView(context, null, 0, R.i.UiKit_Settings_Item_Header).apply { text = "Mark as read" })
        val dmsRow = markRow(context, "Mark All DMs as Read") ?: return
        val serversRow = markRow(context, "Mark All Servers as Read") ?: return
        addView(dmsRow)
        addView(serversRow)
        dmsRow.isEnabled = false
        serversRow.isEnabled = false

        fix.unread { dms, servers, serverChannels ->
            if (!open) return@unread
            dmsRow.text = withCount("Mark All DMs as Read", dms.size)
            serversRow.text = withCount("Mark All Servers as Read", servers.size)
            dmsRow.isEnabled = true
            serversRow.isEnabled = true
            dmsRow.setOnClickListener {
                if (dms.isEmpty()) {
                    Utils.showToast("No unread DMs")
                    return@setOnClickListener
                }
                busy(dmsRow, serversRow, "Marking DMs as read…")
                fix.markDms(dms) {
                    Utils.showToast(if (dms.size == 1) "Marked 1 DM as read" else "Marked ${dms.size} DMs as read")
                    if (open) dismiss()
                }
            }
            serversRow.setOnClickListener {
                if (servers.isEmpty()) {
                    Utils.showToast("No unread servers")
                    return@setOnClickListener
                }
                busy(serversRow, dmsRow, "Marking servers as read…")
                fix.markServers(servers, serverChannels) { failed ->
                    val marked = servers.size - failed
                    Utils.showToast(
                        when {
                            failed == 0 && marked == 1 -> "Marked 1 server as read"
                            failed == 0 -> "Marked $marked servers as read"
                            else -> "Marked $marked of ${servers.size} servers as read"
                        },
                    )
                    if (open) dismiss()
                }
            }
        }
    }

    override fun onDestroyView() {
        open = false
        super.onDestroyView()
    }

    private fun withCount(text: String, count: Int) = if (count == 0) "$text (none unread)" else "$text ($count)"

    private fun busy(row: TextView, other: TextView, text: String) {
        row.text = text
        row.isEnabled = false
        other.isEnabled = false
    }

    /**
     * A copy of the channel long-press sheet's Mark As Read row (its padding, font and the theme's eye icon), from a
     * fresh inflation each, so both rows are their own views.
     */
    private fun markRow(context: Context, text: String): TextView? {
        val sheet = try {
            LayoutInflater.from(context).inflate(Utils.getResId("widget_channels_list_item_actions", "layout"), null)
        } catch (_: Throwable) {
            return null
        }
        val row = sheet.findViewById<TextView>(Utils.getResId("text_action_mark_as_read", "id")) ?: return null
        (row.parent as ViewGroup).removeView(row)
        row.id = View.generateViewId()
        row.text = text
        row.visibility = View.VISIBLE
        return row
    }
}
