package com.github.yutaplug.fixes.logs

import android.content.Context
import android.os.Parcelable
import com.aliucord.Utils
import com.discord.widgets.debugging.WidgetDebugging
import com.github.yutaplug.fixes.Fix
import de.robv.android.xposed.XC_MethodHook

/**
 * Opens [LogReaderPage] on Discord's debug log wherever Discord's own Debug page would open (Aliucord's "Open Debug
 * Log" in its settings). That page can't search, filter or share a big log. Discord starts every screen through one
 * static launcher, `b.a.d.j.d(Context, Class, Parcelable)`, with the screen's class, so it's caught there.
 */
internal class DebugPageSwapFix :
    Fix(
        "Logcat",
        "Debug log",
        "Open Debug Log (in Aliucord's settings) opens a debug log you can search, narrow down to warnings or " +
            "errors and share, save or copy, with tokens and other private data hidden. Tap an entry to see all of " +
            "it. The Logs tab opens it too.",
    ) {
    override val alsoReplaces get() = listOf("DebugLogEnhancer")

    override fun start(context: Context) {
        val launcher = Class.forName("b.a.d.j")
            .getDeclaredMethod("d", Context::class.java, Class::class.java, Parcelable::class.java)
        patcher.patch(
            launcher,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args[1] !== WidgetDebugging::class.java) return
                    val opener = param.args[0] as? Context ?: return
                    try {
                        Utils.openPageWithProxy(opener, LogReaderPage(DiscordLogOrigin()))
                        // Discord's page doesn't open as well.
                        param.result = null
                    } catch (e: Throwable) {
                        logger.error("The debug log couldn't open; Discord's page opens instead", e)
                    }
                }
            },
        )
    }

    override fun stop(context: Context) {}
}
