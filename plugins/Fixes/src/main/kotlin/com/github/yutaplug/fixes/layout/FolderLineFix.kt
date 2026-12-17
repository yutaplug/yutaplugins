package com.github.yutaplug.fixes.layout

import android.content.Context
import android.graphics.Color
import android.view.View
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.aliucord.patcher.Hook
import com.discord.widgets.guilds.list.GuildListItem
import com.discord.widgets.guilds.list.GuildListViewHolder
import com.github.yutaplug.fixes.Fix
import com.github.yutaplug.fixes.OpenActivities
import com.github.yutaplug.fixes.ThemeUi
import java.util.WeakHashMap

/**
 * The line beside the server you're in, also on its folder while that's closed. Discord shows a view for it there, but
 * nothing is in it: its style sets the line as an image, which works for servers' `ImageView` and not for the folder's
 * plain `View`. So it gets the same line as its background.
 */
internal class FolderLineFix :
    Fix(
        "FolderLine",
        "Line beside the open server's folder",
        "When the server you're in is in a closed folder, the folder has the line beside it that servers have, " +
            "instead of nothing or the unread dot.",
    ) {
    private val selectedId by lazy { Utils.getResId("guilds_item_selected", "id") }
    private val shapeId by lazy { Utils.getResId("drawable_rect_guild_selected", "drawable") }

    /** The folders' lines that were given their shape. */
    private val lines = WeakHashMap<View, Boolean>()

    override fun start(context: Context) {
        patcher.patch(
            GuildListViewHolder.FolderViewHolder::class.java.getDeclaredMethod("configure", GuildListItem.FolderItem::class.java),
            Hook { call ->
                val line = (call.thisObject as RecyclerView.ViewHolder).itemView.findViewById<View>(selectedId) ?: return@Hook
                if (line.visibility != View.VISIBLE || line.background != null) return@Hook
                val shape = ContextCompat.getDrawable(line.context, shapeId)?.mutate() ?: return@Hook
                shape.setTint(ThemeUi.color(line.context, "colorInteractiveActive", Color.WHITE))
                line.background = shape
                lines[line] = true
            },
        )
        redrawList()
    }

    override fun stop(context: Context) {
        for (line in ArrayList(lines.keys)) line.background = null
        lines.clear()
    }

    /** The main screen is behind the settings when this is turned on there. */
    private fun redrawList() {
        val listId = Utils.getResId("guild_list", "id")
        Utils.mainThread.post {
            for (screen in OpenActivities.all()) {
                screen.window?.peekDecorView()?.findViewById<RecyclerView>(listId)?.adapter?.notifyDataSetChanged()
            }
        }
    }
}
