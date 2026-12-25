package com.github.yutaplug.fixes.channelmenu

import android.graphics.drawable.Drawable
import android.widget.LinearLayout
import android.widget.TextView
import com.aliucord.Utils
import com.github.yutaplug.fixes.FixAction
import com.github.yutaplug.fixes.channellist.ChannelListParts
import com.github.yutaplug.fixes.messagemenu.MenuFix
import com.github.yutaplug.fixes.messagemenu.MenuPage

/** The menu from holding a thread, with its rows in the user's order. Few are the same as a channel's. */
internal class ThreadMenuFix :
    MenuFix(
        "ThreadMenu",
        "Thread menu",
        "Hide the options you don't use in the menu from holding a thread or a forum post, drag the others into the order " +
            "you want, and put the ones you rarely need behind \"Show more\". Options added by Fixes and other plugins work too.",
        ThreadRows,
        ThreadRows.setUp,
    ) {
    override val plainRowId get() = ThreadRows.MARK_READ
    override val menuLayout get() = "widget_channels_list_item_thread_actions"

    override val fixActions
        get() = listOf(
            FixAction("Choose and sort the options", "Pick which options the menu shows, and drag them into the order you want.", isPage = true) {
                Utils.openPageWithProxy(
                    it,
                    MenuPage(
                        "Thread menu",
                        "Drag an option to move it, or tap it to pick where it goes. Threads and forum posts share this order, " +
                            "and each shows the options it has. An option you don't see here is added by a plugin: open the " +
                            "menu once on a thread that has it.",
                        "Reset the thread menu?",
                        "The options go back to their usual places.",
                        layout,
                    ),
                )
            },
        )

    /** The lines would be anywhere once the rows are moved. */
    override fun onPlaced(list: LinearLayout) = ThreadRows.hideDividers(list)

    override fun colorMoreIcon(row: TextView, icon: Drawable?) {
        icon?.setTint(ChannelListParts.iconColor())
    }
}
