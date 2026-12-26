package com.github.yutaplug.fixes.servericons

import android.content.Context
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.aliucord.Utils
import com.discord.models.guild.Guild
import com.discord.widgets.guilds.list.GuildListViewHolder
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook

/**
 * Server icons stay sharp after servers are moved around.
 *
 * While a server is dragged over another one, Discord shrinks the other's icon to 16dp, as a preview of the folder
 * they'd make. Its own code always loads icons for their full size, but Aliucord's CoreFixes loads them again for the
 * height the icon has right then. A row made again while it's shrunk (the list scrolls during a drag) so gets a tiny
 * picture, and keeps it once it's back to its full size, since the server's icon didn't change.
 *
 * The icon has its full height again while it's being loaded, and only then: it's put back before anything is laid out.
 */
internal class ServerIconQualityFix :
    Fix(
        "ServerIconQuality",
        "Blurry server icons",
        "Server icons no longer turn blurry when you move servers around in the server list.",
    ) {
    override fun start(context: Context) {
        val iconId = Utils.getResId("guilds_item_avatar", "id")
        patcher.patch(
            GuildListViewHolder.GuildViewHolder::class.java.getDeclaredMethod(
                "configureGuildIconImage",
                Guild::class.java,
                Boolean::class.javaPrimitiveType,
            ),
            // The highest priority is first before the method and last after it, so it's around Aliucord's hook.
            object : XC_MethodHook(PRIORITY_HIGHEST) {
                /** The height to put back, or 0. Rows are only filled in on the main thread, one at a time. */
                private var shrunk = 0

                override fun beforeHookedMethod(param: MethodHookParam) {
                    shrunk = 0
                    val icon = (param.thisObject as RecyclerView.ViewHolder).itemView.findViewById<View>(iconId) ?: return
                    // What's around the icon never shrinks, and is as big as the icon normally is.
                    val full = (icon.parent as? View)?.layoutParams?.height ?: return
                    val shape = icon.layoutParams
                    if (shape.height <= 0 || shape.height >= full) return
                    shrunk = shape.height
                    shape.height = full
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    if (shrunk == 0) return
                    val row = (param.thisObject as RecyclerView.ViewHolder).itemView
                    row.findViewById<View>(iconId)?.layoutParams?.height = shrunk
                    shrunk = 0
                }
            },
        )
    }

    override fun stop(context: Context) {}
}
