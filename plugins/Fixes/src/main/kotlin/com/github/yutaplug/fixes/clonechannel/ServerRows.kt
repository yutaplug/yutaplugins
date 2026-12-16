package com.github.yutaplug.fixes.clonechannel

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.fragments.SelectDialog
import com.discord.models.guild.Guild
import com.discord.utilities.extensions.SimpleDraweeViewExtensionsKt
import com.facebook.drawee.view.SimpleDraweeView
import com.github.yutaplug.fixes.ThemeUi

/**
 * A list of servers with their icons to pick one from: Aliucord's [SelectDialog], which only lists text, with the rows
 * of Discord's own server selector (`widget_guild_selector_item`, used when following an announcement channel).
 */
internal class ServerRows private constructor(
    private val servers: List<Guild>,
    private val labelOf: (Guild) -> String,
    private val onPick: (Guild) -> Unit,
) : RecyclerView.Adapter<ServerRows.Row>() {
    class Row(view: View) : RecyclerView.ViewHolder(view) {
        val icon: SimpleDraweeView = view.findViewById(Utils.getResId("item_icon", "id"))

        /** The server's initials, over the icon's place when it has none. */
        val initials: TextView = view.findViewById(Utils.getResId("item_text", "id"))
        val name: TextView = view.findViewById(Utils.getResId("item_name", "id"))

        init {
            view.findViewById<View>(Utils.getResId("item_avatar_wrap", "id")).clipToOutline = true
        }
    }

    override fun getItemCount() = servers.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Row(
        LayoutInflater.from(parent.context).inflate(Utils.getResId("widget_guild_selector_item", "layout"), parent, false),
    )

    override fun onBindViewHolder(row: Row, position: Int) {
        val server = servers[position]
        row.name.text = labelOf(server)
        row.initials.text = if (server.icon.isNullOrEmpty()) server.shortName else null
        SimpleDraweeViewExtensionsKt.setGuildIcon(
            row.icon,
            false,
            server,
            ThemeUi.dp(row.icon.context, 12).toFloat(),
            null,
            ThemeUi.color(row.icon.context, "colorBackgroundPrimary", 0),
            null,
            null,
            false,
            null,
        )
        row.itemView.setOnClickListener { onPick(server) }
    }

    companion object {
        fun show(manager: FragmentManager, title: String, servers: List<Guild>, labelOf: (Guild) -> String, onPick: (Guild) -> Unit) {
            val dialog = SelectDialog()
            dialog.title = title
            dialog.show(manager, "FixesServerPicker")
            manager.executePendingTransactions()
            val list = dialog.view?.findViewById<RecyclerView>(Utils.getResId("settings_language_select_list", "id")) ?: return
            list.adapter = ServerRows(servers, labelOf) {
                dialog.dismiss()
                onPick(it)
            }
        }
    }
}
