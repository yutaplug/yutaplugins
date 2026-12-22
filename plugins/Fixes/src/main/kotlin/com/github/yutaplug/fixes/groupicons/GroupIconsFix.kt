package com.github.yutaplug.fixes.groupicons

import android.content.Context
import com.aliucord.patcher.Hook
import com.discord.utilities.icon.IconUtils
import com.github.yutaplug.fixes.Fix

/**
 * Group DM icons that are asked for in a certain size load, like the one below a forwarded message.
 *
 * Aliucord's CoreFixes ends the links of avatars, banners and server icons with `?animated=`, and so makes Discord's
 * `withSize` add `&size=` instead of `?size=`. A group icon's link has no `?animated=`, so its size became part of the
 * file's name (`.webp&size=64`), which Discord's server refuses. Without a size, as in the DM list, it's fine.
 */
internal class GroupIconsFix :
    Fix(
        "GroupIcons",
        "Group icons in forwards",
        "Shows a group DM's icon below messages forwarded from it again, instead of an empty space.",
    ) {
    override fun start(context: Context) {
        patcher.patch(
            IconUtils::class.java.getDeclaredMethod(
                "getForChannel",
                Long::class.javaPrimitiveType,
                String::class.java,
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Int::class.javaObjectType,
            ),
            Hook { call ->
                if (call.args[4] == null) return@Hook
                val url = call.result as? String ?: return@Hook
                if ('?' !in url) call.result = url.replaceFirst("&size=", "?size=")
            },
        )
    }

    override fun stop(context: Context) {}
}
